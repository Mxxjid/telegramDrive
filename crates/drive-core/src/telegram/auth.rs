//! High-level async Telegram client and phone/2FA authentication manager.

use std::sync::Arc;

use grammers_client::client::{LoginToken, PasswordToken};
use grammers_client::peer::User;
use grammers_client::{Client, SignInError};
use grammers_mtsender::{ConnectionParams, NoRetries, SenderPool};
use tokio::sync::Mutex;
use tokio::task::JoinHandle;
use tracing::{debug, info};

use crate::config::ClientConfig;
use crate::error::DriveError;
use crate::telegram::session::FileSession;
use crate::telegram::{build_proxy_url, map_invocation_error};

/// Current authentication state exposed cleanly across the UniFFI boundary.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum AuthState {
    SignedOut,
    AwaitingCode {
        phone: String,
    },
    AwaitingPassword {
        hint: Option<String>,
    },
    Authorized {
        user_id: i64,
        first_name: String,
        username: Option<String>,
        phone: Option<String>,
    },
}

/// Manages the live `grammers` MTProto connection, SOCKS5 proxy, session file, and login flow.
pub struct TelegramClient {
    config: ClientConfig,
    session: Arc<FileSession>,
    client: Client,
    runner: Mutex<Option<JoinHandle<()>>>,
    pending_login: Mutex<Option<LoginToken>>,
    pending_password: Mutex<Option<PasswordToken>>,
    pending_phone: Mutex<Option<String>>,
}

impl TelegramClient {
    /// Connects to Telegram using `config` (including optional SOCKS5 proxy) and loads session state.
    pub async fn connect(config: ClientConfig) -> Result<Self, DriveError> {
        config.validate()?;
        let proxy_url = match config.proxy.as_ref() {
            Some(proxy) => Some(build_proxy_url(proxy)?),
            None => None,
        };

        let session = Arc::new(FileSession::load_or_default(&config.session_path).await?);

        let mut params = ConnectionParams::default();
        if !config.device_model.trim().is_empty() {
            params.device_model = config.device_model.clone();
        }
        if !config.app_version.trim().is_empty() {
            params.app_version = config.app_version.clone();
        }
        params.proxy_url = proxy_url;
        // Let TransferScheduler surface explicit FLOOD_WAIT backoff instead of sleeping inside grammers.
        params.retry_policy = Box::new(NoRetries);

        let pool = SenderPool::with_configuration(
            Arc::clone(&session),
            config.credentials.api_id,
            params,
        );
        let client = Client::new(pool.handle);
        // Updates channel is intentionally dropped for now; Phase 2 syncs on demand.
        drop(pool.updates);
        let runner_handle = tokio::spawn(pool.runner.run());

        info!(
            proxied = config.proxy.is_some(),
            "telegram MTProto sender pool initialized"
        );

        Ok(Self {
            config,
            session,
            client,
            runner: Mutex::new(Some(runner_handle)),
            pending_login: Mutex::new(None),
            pending_password: Mutex::new(None),
            pending_phone: Mutex::new(None),
        })
    }

    /// Returns a reference to the underlying `grammers_client::Client`.
    pub fn client(&self) -> &Client {
        &self.client
    }

    /// Returns the atomic file-backed session handle.
    pub fn session(&self) -> &Arc<FileSession> {
        &self.session
    }

    /// Determines the current authorization or pending login step.
    pub async fn auth_state(&self) -> Result<AuthState, DriveError> {
        let authorized = self
            .client
            .is_authorized()
            .await
            .map_err(|e| map_invocation_error(&e))?;

        if authorized {
            let me = self
                .client
                .get_me()
                .await
                .map_err(|e| map_invocation_error(&e))?;
            return Ok(user_to_auth_state(&me));
        }

        if let Some(token) = self.pending_password.lock().await.as_ref() {
            return Ok(AuthState::AwaitingPassword {
                hint: token.hint().map(str::to_string),
            });
        }
        if let Some(phone) = self.pending_phone.lock().await.as_ref() {
            return Ok(AuthState::AwaitingCode {
                phone: phone.clone(),
            });
        }

        Ok(AuthState::SignedOut)
    }

    /// Requests a login code for `phone` and stores the login token safely in memory.
    pub async fn request_login_code(&self, phone: &str) -> Result<AuthState, DriveError> {
        let normalized = phone.trim();
        if normalized.is_empty() {
            return Err(DriveError::InvalidInput(
                "phone number must not be empty".into(),
            ));
        }

        let token = self
            .client
            .request_login_code(normalized, &self.config.credentials.api_hash)
            .await
            .map_err(|e| map_invocation_error(&e))?;

        *self.pending_login.lock().await = Some(token);
        *self.pending_password.lock().await = None;
        *self.pending_phone.lock().await = Some(normalized.to_string());

        debug!("telegram login code requested");
        Ok(AuthState::AwaitingCode {
            phone: normalized.to_string(),
        })
    }

    /// Completes phone login using the verification `code`.
    ///
    /// If 2FA is enabled, transitions cleanly to [`AuthState::AwaitingPassword`] without failing.
    pub async fn sign_in_with_code(&self, code: &str) -> Result<AuthState, DriveError> {
        let normalized = code.trim();
        if normalized.is_empty() {
            return Err(DriveError::InvalidInput(
                "verification code must not be empty".into(),
            ));
        }

        let token = self.pending_login.lock().await.take().ok_or_else(|| {
            DriveError::InvalidInput("no pending login code request".into())
        })?;

        match self.client.sign_in(&token, normalized).await {
            Ok(user) => {
                *self.pending_password.lock().await = None;
                *self.pending_phone.lock().await = None;
                self.session.save().await?;
                Ok(user_to_auth_state(&user))
            }
            Err(SignInError::PasswordRequired(pw_token)) => {
                let hint = pw_token.hint().map(str::to_string);
                *self.pending_password.lock().await = Some(pw_token);
                debug!("telegram 2FA password required");
                Ok(AuthState::AwaitingPassword { hint })
            }
            Err(SignInError::InvalidCode) => {
                // Keep token so user can retry entering the code.
                *self.pending_login.lock().await = Some(token);
                Err(DriveError::InvalidInput("invalid login code".into()))
            }
            Err(SignInError::SignUpRequired) => Err(DriveError::InvalidInput(
                "account not registered; please sign up with an official Telegram app first".into(),
            )),
            Err(SignInError::InvalidPassword(pw_token)) => {
                *self.pending_password.lock().await = Some(pw_token);
                Err(DriveError::InvalidInput("invalid 2FA password".into()))
            }
            Err(SignInError::Other(err)) => {
                *self.pending_login.lock().await = Some(token);
                Err(map_invocation_error(&err))
            }
        }
    }

    /// Completes 2FA login using the account's cloud password.
    pub async fn check_password(&self, password: &str) -> Result<AuthState, DriveError> {
        if password.is_empty() {
            return Err(DriveError::InvalidInput(
                "2FA password must not be empty".into(),
            ));
        }

        let pw_token = self.pending_password.lock().await.take().ok_or_else(|| {
            DriveError::InvalidInput("no pending 2FA password challenge".into())
        })?;

        match self.client.check_password(pw_token, password.as_bytes()).await {
            Ok(user) => {
                *self.pending_login.lock().await = None;
                *self.pending_phone.lock().await = None;
                self.session.save().await?;
                Ok(user_to_auth_state(&user))
            }
            Err(SignInError::InvalidPassword(pw_token)) => {
                *self.pending_password.lock().await = Some(pw_token);
                Err(DriveError::InvalidInput("invalid 2FA password".into()))
            }
            Err(SignInError::Other(err)) => Err(map_invocation_error(&err)),
            Err(other) => Err(DriveError::Internal(other.to_string())),
        }
    }

    /// Signs out remotely (best-effort), clears pending auth tokens, disconnects, and wipes local session state.
    pub async fn sign_out(&self) -> Result<(), DriveError> {
        if self.client.is_authorized().await.unwrap_or(false) {
            let _ = self.client.sign_out().await;
        }
        *self.pending_login.lock().await = None;
        *self.pending_password.lock().await = None;
        *self.pending_phone.lock().await = None;

        self.client.disconnect();
        if let Some(handle) = self.runner.lock().await.take() {
            let _ = handle.await;
        }
        self.session.clear_and_remove().await?;
        info!("signed out and cleared local session");
        Ok(())
    }
}

impl Drop for TelegramClient {
    fn drop(&mut self) {
        self.client.disconnect();
    }
}

fn user_to_auth_state(user: &User) -> AuthState {
    AuthState::Authorized {
        user_id: user.id().bare_id_unchecked(),
        first_name: user.first_name().unwrap_or_default().to_string(),
        username: user.username().map(str::to_string),
        phone: user.phone().map(str::to_string),
    }
}
