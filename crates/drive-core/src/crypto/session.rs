//! In-memory Vault passphrase verifier and zeroizing 256-bit key session manager.

use std::ptr;
use std::sync::atomic::{compiler_fence, Ordering};
use std::sync::RwLock;

use aes_gcm::aead::{Aead, KeyInit};
use aes_gcm::{Aes256Gcm, Key, Nonce};
use rand::rngs::OsRng;
use rand::RngCore;
use serde::{Deserialize, Serialize};

use crate::crypto::vault::{derive_key, generate_salt};
use crate::db::Database;
use crate::error::DriveError;

const VAULT_VERIFIER_SETTING_KEY: &str = "vault_verifier_v1";
const VERIFIER_PLAINTEXT: &[u8] = b"TDV1-VAULT-VERIFIER-OK";
const VERIFIER_NONCE_LEN: usize = 12;
pub const MIN_VAULT_PASSPHRASE_LEN: usize = 6;

/// Lifecycle state of the zero-knowledge Vault key manager.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum VaultStatus {
    Uninitialized,
    Locked,
    Unlocked,
}

/// Owned 256-bit encryption key that zeroes its memory on drop.
pub struct ZeroizingKey {
    bytes: [u8; 32],
}

impl ZeroizingKey {
    pub fn from_bytes(bytes: [u8; 32]) -> Self {
        Self { bytes }
    }

    pub fn as_bytes(&self) -> &[u8; 32] {
        &self.bytes
    }
}

impl Drop for ZeroizingKey {
    fn drop(&mut self) {
        zeroize_key(&mut self.bytes);
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
struct VaultVerifierRecord {
    version: u8,
    salt_hex: String,
    nonce_hex: String,
    ciphertext_hex: String,
}

/// Thread-safe in-memory Vault key manager storing only an Argon2id + AES-GCM check block on disk.
///
/// Neither the user passphrase nor the derived 256-bit key is ever persisted to SQLite.
pub struct VaultSession {
    db: Database,
    active_key: RwLock<Option<[u8; 32]>>,
}

impl VaultSession {
    pub fn new(db: Database) -> Self {
        Self {
            db,
            active_key: RwLock::new(None),
        }
    }

    /// Returns whether the Vault has not been set up yet, is locked, or holds an unlocked key.
    pub fn status(&self) -> Result<VaultStatus, DriveError> {
        let unlocked = self
            .active_key
            .read()
            .map_err(|_| DriveError::Internal("vault lock poisoned".into()))?
            .is_some();
        if unlocked {
            return Ok(VaultStatus::Unlocked);
        }
        if self.db.get_setting(VAULT_VERIFIER_SETTING_KEY)?.is_some() {
            Ok(VaultStatus::Locked)
        } else {
            Ok(VaultStatus::Uninitialized)
        }
    }

    /// Fast check indicating whether an unlocked Vault key is currently held in memory.
    pub fn is_unlocked(&self) -> bool {
        self.active_key
            .read()
            .map(|guard| guard.is_some())
            .unwrap_or(false)
    }

    /// Initializes a new Vault verifier in SQLite and unlocks the derived key in memory.
    pub fn setup(&self, passphrase: &str) -> Result<(), DriveError> {
        if self.db.get_setting(VAULT_VERIFIER_SETTING_KEY)?.is_some() {
            return Err(DriveError::InvalidInput(
                "vault is already initialized".into(),
            ));
        }
        if passphrase.chars().count() < MIN_VAULT_PASSPHRASE_LEN {
            return Err(DriveError::InvalidInput(format!(
                "vault passphrase must be at least {MIN_VAULT_PASSPHRASE_LEN} characters"
            )));
        }

        let salt = generate_salt();
        let mut key = derive_key(passphrase, &salt)?;

        let mut nonce_bytes = [0u8; VERIFIER_NONCE_LEN];
        OsRng.fill_bytes(&mut nonce_bytes);
        let cipher = Aes256Gcm::new(Key::<Aes256Gcm>::from_slice(&key));
        let ciphertext = cipher
            .encrypt(Nonce::from_slice(&nonce_bytes), VERIFIER_PLAINTEXT)
            .map_err(|_| {
                zeroize_key(&mut key);
                DriveError::Crypto("failed to create vault verifier".into())
            })?;

        let record = VaultVerifierRecord {
            version: 1,
            salt_hex: hex_encode(&salt),
            nonce_hex: hex_encode(&nonce_bytes),
            ciphertext_hex: hex_encode(&ciphertext),
        };
        let encoded = serde_json::to_string(&record).map_err(|e| {
            zeroize_key(&mut key);
            DriveError::from(e)
        })?;

        if let Err(err) = self.db.set_setting(VAULT_VERIFIER_SETTING_KEY, &encoded) {
            zeroize_key(&mut key);
            return Err(err);
        }

        let mut guard = self.active_key.write().map_err(|_| {
            zeroize_key(&mut key);
            DriveError::Internal("vault lock poisoned".into())
        })?;
        if let Some(mut old) = guard.replace(key) {
            zeroize_key(&mut old);
        }
        zeroize_key(&mut key);
        Ok(())
    }

    /// Verifies `passphrase` via Argon2id + AES-GCM check block and unlocks the key in memory.
    pub fn unlock(&self, passphrase: &str) -> Result<(), DriveError> {
        let raw = self
            .db
            .get_setting(VAULT_VERIFIER_SETTING_KEY)?
            .ok_or_else(|| DriveError::InvalidInput("vault is not initialized".into()))?;
        let record: VaultVerifierRecord = serde_json::from_str(&raw)
            .map_err(|_| DriveError::Crypto("corrupted vault verifier record".into()))?;
        if record.version != 1 {
            return Err(DriveError::Crypto(format!(
                "unsupported vault verifier version: {}",
                record.version
            )));
        }

        let salt_vec = hex_decode(&record.salt_hex)
            .map_err(|_| DriveError::Crypto("invalid vault verifier salt".into()))?;
        let salt: [u8; 16] = salt_vec
            .try_into()
            .map_err(|_| DriveError::Crypto("invalid vault verifier salt length".into()))?;

        let nonce_vec = hex_decode(&record.nonce_hex)
            .map_err(|_| DriveError::Crypto("invalid vault verifier nonce".into()))?;
        let nonce_bytes: [u8; VERIFIER_NONCE_LEN] = nonce_vec
            .try_into()
            .map_err(|_| DriveError::Crypto("invalid vault verifier nonce length".into()))?;

        let ciphertext = hex_decode(&record.ciphertext_hex)
            .map_err(|_| DriveError::Crypto("invalid vault verifier ciphertext".into()))?;

        let mut candidate = derive_key(passphrase, &salt)?;
        let cipher = Aes256Gcm::new(Key::<Aes256Gcm>::from_slice(&candidate));
        let decrypted = cipher
            .decrypt(Nonce::from_slice(&nonce_bytes), ciphertext.as_slice())
            .map_err(|_| {
                zeroize_key(&mut candidate);
                DriveError::Crypto("incorrect vault passphrase".into())
            })?;

        if decrypted != VERIFIER_PLAINTEXT {
            zeroize_key(&mut candidate);
            return Err(DriveError::Crypto("incorrect vault passphrase".into()));
        }

        let mut guard = self.active_key.write().map_err(|_| {
            zeroize_key(&mut candidate);
            DriveError::Internal("vault lock poisoned".into())
        })?;
        if let Some(mut old) = guard.replace(candidate) {
            zeroize_key(&mut old);
        }
        zeroize_key(&mut candidate);
        Ok(())
    }

    /// Immediately overwrites and drops the in-memory encryption key.
    pub fn lock(&self) {
        if let Ok(mut guard) = self.active_key.write() {
            if let Some(mut key) = guard.take() {
                zeroize_key(&mut key);
            }
        }
    }

    /// Returns a short-lived zeroizing copy of the active key, or an error if locked.
    pub fn key_copy(&self) -> Result<ZeroizingKey, DriveError> {
        let guard = self
            .active_key
            .read()
            .map_err(|_| DriveError::Internal("vault lock poisoned".into()))?;
        match *guard {
            Some(key) => Ok(ZeroizingKey::from_bytes(key)),
            None => Err(DriveError::Crypto("vault is locked".into())),
        }
    }
}

impl Drop for VaultSession {
    fn drop(&mut self) {
        self.lock();
    }
}

/// Volatile memory overwrite preventing dead-store elimination of secret key bytes.
pub fn zeroize_key(key: &mut [u8; 32]) {
    for byte in key.iter_mut() {
        // SAFETY: `byte` is a valid, aligned mutable reference to initialized memory.
        unsafe {
            ptr::write_volatile(byte, 0);
        }
    }
    compiler_fence(Ordering::SeqCst);
}

fn hex_encode(bytes: &[u8]) -> String {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(bytes.len() * 2);
    for &b in bytes {
        out.push(HEX[(b >> 4) as usize] as char);
        out.push(HEX[(b & 0x0f) as usize] as char);
    }
    out
}

fn hex_decode(raw: &str) -> Result<Vec<u8>, ()> {
    if raw.len() % 2 != 0 {
        return Err(());
    }
    let bytes = raw.as_bytes();
    let mut out = Vec::with_capacity(bytes.len() / 2);
    let mut i = 0;
    while i < bytes.len() {
        let hi = from_hex_nibble(bytes[i])?;
        let lo = from_hex_nibble(bytes[i + 1])?;
        out.push((hi << 4) | lo);
        i += 2;
    }
    Ok(out)
}

fn from_hex_nibble(b: u8) -> Result<u8, ()> {
    match b {
        b'0'..=b'9' => Ok(b - b'0'),
        b'a'..=b'f' => Ok(b - b'a' + 10),
        b'A'..=b'F' => Ok(b - b'A' + 10),
        _ => Err(()),
    }
}
