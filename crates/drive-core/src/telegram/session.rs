//! Pure-Rust atomic file-backed `grammers_session::Session` (avoids `libsql`/`rusqlite` conflicts).

use std::collections::HashMap;
use std::fmt;
use std::io::ErrorKind;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, MutexGuard};

use grammers_session::types::{
    ChannelState, DcOption, PeerId, PeerInfo, UpdateState, UpdatesState,
};
use grammers_session::{BoxFuture, Session, SessionData};
use serde::{Deserialize, Serialize};
use tokio::io::AsyncWriteExt;

use crate::error::DriveError;

#[derive(Serialize, Deserialize)]
struct PersistedSession {
    home_dc: i32,
    dc_options: HashMap<i32, DcOption>,
    peer_infos: Vec<(PeerId, PeerInfo)>,
    updates_state: UpdatesState,
}

impl PersistedSession {
    fn from_data(data: &SessionData) -> Self {
        Self {
            home_dc: data.home_dc,
            dc_options: data.dc_options.clone(),
            peer_infos: data
                .peer_infos
                .iter()
                .map(|(k, v)| (*k, v.clone()))
                .collect(),
            updates_state: data.updates_state.clone(),
        }
    }

    fn into_data(self) -> SessionData {
        SessionData {
            home_dc: self.home_dc,
            dc_options: self.dc_options,
            peer_infos: self.peer_infos.into_iter().collect(),
            updates_state: self.updates_state,
        }
    }
}

/// Error returned by [`FileSession`] operations.
#[derive(Debug)]
pub struct FileSessionError(String);

impl FileSessionError {
    fn new(msg: impl Into<String>) -> Self {
        Self(msg.into())
    }
}

impl fmt::Display for FileSessionError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.0)
    }
}

impl std::error::Error for FileSessionError {}

/// Atomic JSON-backed session storage implementing `grammers_session::Session`.
pub struct FileSession {
    path: PathBuf,
    data: Mutex<SessionData>,
    // Serializes atomic temp-file writes; lock order is strictly `save_lock -> data`.
    save_lock: tokio::sync::Mutex<()>,
}

impl FileSession {
    /// Loads session state from `path` if present, otherwise initializes default Telegram DCs.
    pub async fn load_or_default(path: impl Into<PathBuf>) -> Result<Self, DriveError> {
        let path = path.into();
        let data = match tokio::fs::read(&path).await {
            Ok(bytes) => {
                let persisted: PersistedSession = serde_json::from_slice(&bytes)
                    .map_err(|e| DriveError::Storage(format!("corrupt session file: {e}")))?;
                persisted.into_data()
            }
            Err(err) if err.kind() == ErrorKind::NotFound => SessionData::default(),
            Err(err) => return Err(DriveError::from(err)),
        };

        Ok(Self {
            path,
            data: Mutex::new(data),
            save_lock: tokio::sync::Mutex::new(()),
        })
    }

    /// Returns the filesystem path where session state is stored.
    pub fn path(&self) -> &Path {
        &self.path
    }

    /// Atomically persists the current session snapshot via temp file + `sync_all` + rename.
    pub async fn save(&self) -> Result<(), DriveError> {
        self.save_inner()
            .await
            .map_err(|e| DriveError::Storage(e.0))
    }

    /// Resets in-memory state and removes the session file from disk.
    pub async fn clear_and_remove(&self) -> Result<(), DriveError> {
        let _guard = self.save_lock.lock().await;
        {
            let mut data = self
                .data
                .lock()
                .map_err(|_| DriveError::Internal("session mutex poisoned".into()))?;
            *data = SessionData::default();
        }
        match tokio::fs::remove_file(&self.path).await {
            Ok(()) => Ok(()),
            Err(err) if err.kind() == ErrorKind::NotFound => Ok(()),
            Err(err) => Err(DriveError::from(err)),
        }
    }

    fn lock_data(&self) -> Result<MutexGuard<'_, SessionData>, FileSessionError> {
        self.data
            .lock()
            .map_err(|_| FileSessionError::new("session lock is poisoned"))
    }

    async fn save_inner(&self) -> Result<(), FileSessionError> {
        let _guard = self.save_lock.lock().await;
        let payload = {
            let data = self.lock_data()?;
            let snapshot = PersistedSession::from_data(&data);
            serde_json::to_vec(&snapshot)
                .map_err(|e| FileSessionError::new(format!("serialize session failed: {e}")))?
        };

        if let Some(parent) = self.path.parent() {
            if !parent.as_os_str().is_empty() {
                tokio::fs::create_dir_all(parent)
                    .await
                    .map_err(|e| FileSessionError::new(format!("create session dir failed: {e}")))?;
            }
        }

        let mut tmp_os = self.path.as_os_str().to_os_string();
        tmp_os.push(".tmp");
        let tmp_path = PathBuf::from(tmp_os);

        let mut file = tokio::fs::File::create(&tmp_path)
            .await
            .map_err(|e| FileSessionError::new(format!("create temp session failed: {e}")))?;
        file.write_all(&payload)
            .await
            .map_err(|e| FileSessionError::new(format!("write temp session failed: {e}")))?;
        file.sync_all()
            .await
            .map_err(|e| FileSessionError::new(format!("sync temp session failed: {e}")))?;
        drop(file);

        tokio::fs::rename(&tmp_path, &self.path)
            .await
            .map_err(|e| FileSessionError::new(format!("commit session file failed: {e}")))?;

        Ok(())
    }
}

impl Session for FileSession {
    type Error = FileSessionError;

    fn home_dc_id(&self) -> Result<i32, Self::Error> {
        Ok(self.lock_data()?.home_dc)
    }

    fn set_home_dc_id(&self, dc_id: i32) -> BoxFuture<'_, Result<(), Self::Error>> {
        Box::pin(async move {
            self.lock_data()?.home_dc = dc_id;
            self.save_inner().await
        })
    }

    fn dc_option(&self, dc_id: i32) -> Result<Option<DcOption>, Self::Error> {
        Ok(self.lock_data()?.dc_options.get(&dc_id).cloned())
    }

    fn set_dc_option(&self, dc_option: &DcOption) -> BoxFuture<'_, Result<(), Self::Error>> {
        let dc_option = dc_option.clone();
        Box::pin(async move {
            self.lock_data()?
                .dc_options
                .insert(dc_option.id, dc_option);
            self.save_inner().await
        })
    }

    fn peer(&self, peer: PeerId) -> BoxFuture<'_, Result<Option<PeerInfo>, Self::Error>> {
        Box::pin(async move { Ok(self.lock_data()?.peer_infos.get(&peer).cloned()) })
    }

    fn cache_peer(&self, peer: PeerInfo) -> BoxFuture<'_, Result<(), Self::Error>> {
        Box::pin(async move {
            {
                let mut data = self.lock_data()?;
                data.peer_infos
                    .entry(peer.id())
                    .or_insert_with(|| peer.clone())
                    .extend_info(&peer);
            }
            self.save_inner().await
        })
    }

    fn cache_peers(&self, peers: Vec<PeerInfo>) -> BoxFuture<'_, Result<(), Self::Error>> {
        Box::pin(async move {
            if peers.is_empty() {
                return Ok(());
            }
            {
                let mut data = self.lock_data()?;
                for peer in peers {
                    data.peer_infos
                        .entry(peer.id())
                        .or_insert_with(|| peer.clone())
                        .extend_info(&peer);
                }
            }
            self.save_inner().await
        })
    }

    fn updates_state(&self) -> BoxFuture<'_, Result<UpdatesState, Self::Error>> {
        Box::pin(async move { Ok(self.lock_data()?.updates_state.clone()) })
    }

    fn set_update_state(&self, update: UpdateState) -> BoxFuture<'_, Result<(), Self::Error>> {
        Box::pin(async move {
            {
                let mut data = self.lock_data()?;
                match update {
                    UpdateState::All(updates_state) => {
                        data.updates_state = updates_state;
                    }
                    UpdateState::Primary { pts, date, seq } => {
                        data.updates_state.pts = pts;
                        data.updates_state.date = date;
                        data.updates_state.seq = seq;
                    }
                    UpdateState::Secondary { qts } => {
                        data.updates_state.qts = qts;
                    }
                    UpdateState::Channel { id, pts } => {
                        data.updates_state.channels.retain(|c| c.id != id);
                        data.updates_state.channels.push(ChannelState { id, pts });
                    }
                }
            }
            self.save_inner().await
        })
    }
}
