//! Seek-friendly streaming `TDV1` Vault format using AES-256-GCM and Argon2id.
//!
//! Layout:
//! - Header (33 bytes): `[magic: b"TDV1" (4)][version: 1u8 (1)][chunk_size: u32 LE (4)][salt (16)][nonce_prefix (8)]`
//! - Body: consecutive AES-256-GCM ciphertext chunks (`plaintext_len + 16`-byte tag) with no per-chunk framing.
//!   Chunk `i` starts at offset `33 + i * (chunk_size + 16)` for direct random-access decryption.
//! - Nonce (12 bytes): `[nonce_prefix (8) || chunk_index (u32 BE)]`
//! - AAD (10 bytes): `[magic (4) || version (1) || chunk_index (u32 BE) || is_final (u8)]`

use std::io::{self, Read, Write};

use aes_gcm::aead::{Aead, KeyInit, Payload};
use aes_gcm::{Aes256Gcm, Key, Nonce};
use argon2::{Algorithm, Argon2, Params, Version};
use rand::rngs::OsRng;
use rand::RngCore;

use crate::error::DriveError;

pub const TDV1_MAGIC: [u8; 4] = *b"TDV1";
pub const TDV1_VERSION: u8 = 1;
pub const DEFAULT_CHUNK_SIZE: u32 = 1024 * 1024;
pub const MAX_CHUNK_SIZE: u32 = 64 * 1024 * 1024;
pub const HEADER_SIZE: usize = 33;
pub const TAG_SIZE: usize = 16;

/// Mobile-safe Argon2id parameters (16 MiB RAM, 2 iterations, 1 lane).
pub const ARGON2_MEMORY_KIB: u32 = 16 * 1024;
pub const ARGON2_ITERATIONS: u32 = 2;
pub const ARGON2_PARALLELISM: u32 = 1;

/// Parsed `TDV1` file header containing only non-secret framing metadata.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct VaultHeader {
    pub version: u8,
    pub chunk_size: u32,
    pub salt: [u8; 16],
    pub nonce_prefix: [u8; 8],
}

impl VaultHeader {
    /// Serializes the header into its fixed 33-byte wire representation.
    pub fn to_bytes(&self) -> [u8; HEADER_SIZE] {
        let mut out = [0u8; HEADER_SIZE];
        out[0..4].copy_from_slice(&TDV1_MAGIC);
        out[4] = self.version;
        out[5..9].copy_from_slice(&self.chunk_size.to_le_bytes());
        out[9..25].copy_from_slice(&self.salt);
        out[25..33].copy_from_slice(&self.nonce_prefix);
        out
    }

    /// Parses and validates a 33-byte `TDV1` header.
    pub fn from_bytes(bytes: &[u8; HEADER_SIZE]) -> Result<Self, DriveError> {
        if bytes[0..4] != TDV1_MAGIC {
            return Err(DriveError::Crypto("invalid vault magic header".into()));
        }
        let version = bytes[4];
        if version != TDV1_VERSION {
            return Err(DriveError::Crypto(format!(
                "unsupported vault format version: {version}"
            )));
        }
        let chunk_size = u32::from_le_bytes([bytes[5], bytes[6], bytes[7], bytes[8]]);
        validate_chunk_size(chunk_size)?;

        let mut salt = [0u8; 16];
        salt.copy_from_slice(&bytes[9..25]);

        let mut nonce_prefix = [0u8; 8];
        nonce_prefix.copy_from_slice(&bytes[25..33]);

        Ok(Self {
            version,
            chunk_size,
            salt,
            nonce_prefix,
        })
    }

    /// Computes the byte offset of encrypted chunk `chunk_index` within the `TDV1` stream.
    pub fn encrypted_chunk_offset(&self, chunk_index: u32) -> Option<u64> {
        let stride = u64::from(self.chunk_size).checked_add(TAG_SIZE as u64)?;
        (HEADER_SIZE as u64).checked_add(u64::from(chunk_index).checked_mul(stride)?)
    }
}

/// Generates a fresh 16-byte random salt for Argon2id key derivation.
pub fn generate_salt() -> [u8; 16] {
    let mut salt = [0u8; 16];
    OsRng.fill_bytes(&mut salt);
    salt
}

/// Computes the exact ciphertext byte length produced by [`encrypt_stream`] for `plaintext_size`.
pub fn encrypted_file_size(plaintext_size: u64, chunk_size: u32) -> Result<u64, DriveError> {
    validate_chunk_size(chunk_size)?;
    let num_chunks = if plaintext_size == 0 {
        1_u64
    } else {
        plaintext_size.div_ceil(u64::from(chunk_size))
    };
    let tags = num_chunks
        .checked_mul(TAG_SIZE as u64)
        .ok_or_else(|| DriveError::Crypto("encrypted size overflow".into()))?;
    (HEADER_SIZE as u64)
        .checked_add(plaintext_size)
        .and_then(|v| v.checked_add(tags))
        .ok_or_else(|| DriveError::Crypto("encrypted size overflow".into()))
}

/// Parses a `TDV1` header from an arbitrary byte slice containing at least [`HEADER_SIZE`] bytes.
pub fn read_header_from_slice(bytes: &[u8]) -> Result<VaultHeader, DriveError> {
    if bytes.len() < HEADER_SIZE {
        return Err(DriveError::Crypto("truncated vault header".into()));
    }
    let arr: &[u8; HEADER_SIZE] = bytes[..HEADER_SIZE]
        .try_into()
        .map_err(|_| DriveError::Crypto("truncated vault header".into()))?;
    VaultHeader::from_bytes(arr)
}

/// Derives a 256-bit key from `passphrase` and `salt` using mobile-tuned Argon2id.
pub fn derive_key(passphrase: &str, salt: &[u8; 16]) -> Result<[u8; 32], DriveError> {
    let params = Params::new(
        ARGON2_MEMORY_KIB,
        ARGON2_ITERATIONS,
        ARGON2_PARALLELISM,
        Some(32),
    )
    .map_err(|e| DriveError::Crypto(format!("invalid Argon2 parameters: {e}")))?;

    let argon2 = Argon2::new(Algorithm::Argon2id, Version::V0x13, params);
    let mut key = [0u8; 32];
    argon2
        .hash_password_into(passphrase.as_bytes(), salt, &mut key)
        .map_err(|e| DriveError::Crypto(format!("key derivation failed: {e}")))?;
    Ok(key)
}

/// Encrypts `reader` into `writer` using bounded fixed-size plaintext chunks.
///
/// Empty inputs produce a valid header followed by a single authenticated empty final chunk
/// so truncation after the header is always detectable.
pub fn encrypt_stream<R: Read, W: Write>(
    reader: &mut R,
    writer: &mut W,
    key: &[u8; 32],
    salt: [u8; 16],
    chunk_size: u32,
) -> Result<VaultHeader, DriveError> {
    validate_chunk_size(chunk_size)?;

    let mut nonce_prefix = [0u8; 8];
    OsRng.fill_bytes(&mut nonce_prefix);

    let header = VaultHeader {
        version: TDV1_VERSION,
        chunk_size,
        salt,
        nonce_prefix,
    };
    writer.write_all(&header.to_bytes())?;

    let cipher = Aes256Gcm::new(Key::<Aes256Gcm>::from_slice(key));
    let plain_chunk_len = chunk_size as usize;
    let mut current = vec![0u8; plain_chunk_len];
    let mut next = vec![0u8; plain_chunk_len];

    let mut current_len = read_exact_or_eof(reader, &mut current)?;
    if current_len == 0 {
        let ciphertext = encrypt_chunk_with_cipher(&cipher, &header, 0, true, &[])?;
        writer.write_all(&ciphertext)?;
        writer.flush()?;
        return Ok(header);
    }

    let mut chunk_index: u32 = 0;
    loop {
        let next_len = if current_len < plain_chunk_len {
            0
        } else {
            read_exact_or_eof(reader, &mut next)?
        };
        let is_final = next_len == 0;

        let ciphertext =
            encrypt_chunk_with_cipher(&cipher, &header, chunk_index, is_final, &current[..current_len])?;
        writer.write_all(&ciphertext)?;

        if is_final {
            break;
        }

        std::mem::swap(&mut current, &mut next);
        current_len = next_len;
        chunk_index = chunk_index
            .checked_add(1)
            .ok_or_else(|| DriveError::Crypto("vault chunk index overflow".into()))?;
    }

    writer.flush()?;
    Ok(header)
}

/// Decrypts a `TDV1` stream from `reader` into `writer`, verifying chunk order and finality.
pub fn decrypt_stream<R: Read, W: Write>(
    reader: &mut R,
    writer: &mut W,
    key: &[u8; 32],
) -> Result<(), DriveError> {
    let mut header_bytes = [0u8; HEADER_SIZE];
    let header_read = read_exact_or_eof(reader, &mut header_bytes)?;
    if header_read != HEADER_SIZE {
        return Err(DriveError::Crypto("truncated vault header".into()));
    }
    let header = VaultHeader::from_bytes(&header_bytes)?;

    let enc_chunk_len = (header.chunk_size as usize)
        .checked_add(TAG_SIZE)
        .ok_or_else(|| DriveError::Crypto("encrypted chunk size overflow".into()))?;
    let cipher = Aes256Gcm::new(Key::<Aes256Gcm>::from_slice(key));

    let mut current = vec![0u8; enc_chunk_len];
    let mut next = vec![0u8; enc_chunk_len];

    let mut current_len = read_exact_or_eof(reader, &mut current)?;
    if current_len == 0 {
        return Err(DriveError::Crypto(
            "truncated vault stream: missing final chunk".into(),
        ));
    }

    let mut chunk_index: u32 = 0;
    loop {
        let next_len = if current_len < enc_chunk_len {
            0
        } else {
            read_exact_or_eof(reader, &mut next)?
        };
        let is_final = next_len == 0;

        let plaintext = decrypt_chunk_with_cipher(
            &cipher,
            &header,
            chunk_index,
            is_final,
            &current[..current_len],
        )?;
        writer.write_all(&plaintext)?;

        if is_final {
            break;
        }

        std::mem::swap(&mut current, &mut next);
        current_len = next_len;
        chunk_index = chunk_index
            .checked_add(1)
            .ok_or_else(|| DriveError::Crypto("vault chunk index overflow".into()))?;
    }

    writer.flush()?;
    Ok(())
}

/// Decrypts a single `TDV1` chunk for random-access streaming (e.g., encrypted video seeking).
pub fn decrypt_chunk(
    header: &VaultHeader,
    key: &[u8; 32],
    chunk_index: u32,
    is_final: bool,
    ciphertext_with_tag: &[u8],
) -> Result<Vec<u8>, DriveError> {
    if header.version != TDV1_VERSION {
        return Err(DriveError::Crypto(format!(
            "unsupported vault format version: {}",
            header.version
        )));
    }
    validate_chunk_size(header.chunk_size)?;
    let cipher = Aes256Gcm::new(Key::<Aes256Gcm>::from_slice(key));
    decrypt_chunk_with_cipher(&cipher, header, chunk_index, is_final, ciphertext_with_tag)
}

fn encrypt_chunk_with_cipher(
    cipher: &Aes256Gcm,
    header: &VaultHeader,
    chunk_index: u32,
    is_final: bool,
    plaintext: &[u8],
) -> Result<Vec<u8>, DriveError> {
    let nonce_bytes = build_nonce(&header.nonce_prefix, chunk_index);
    let aad = build_aad(header.version, chunk_index, is_final);
    cipher
        .encrypt(
            Nonce::from_slice(&nonce_bytes),
            Payload {
                msg: plaintext,
                aad: &aad,
            },
        )
        .map_err(|_| DriveError::Crypto(format!("failed to encrypt chunk {chunk_index}")))
}

fn decrypt_chunk_with_cipher(
    cipher: &Aes256Gcm,
    header: &VaultHeader,
    chunk_index: u32,
    is_final: bool,
    ciphertext_with_tag: &[u8],
) -> Result<Vec<u8>, DriveError> {
    if ciphertext_with_tag.len() < TAG_SIZE {
        return Err(DriveError::Crypto(format!(
            "truncated vault chunk {chunk_index}"
        )));
    }
    let nonce_bytes = build_nonce(&header.nonce_prefix, chunk_index);
    let aad = build_aad(header.version, chunk_index, is_final);
    cipher
        .decrypt(
            Nonce::from_slice(&nonce_bytes),
            Payload {
                msg: ciphertext_with_tag,
                aad: &aad,
            },
        )
        .map_err(|_| {
            DriveError::Crypto(format!(
                "authentication failed for chunk {chunk_index}"
            ))
        })
}

fn build_nonce(nonce_prefix: &[u8; 8], chunk_index: u32) -> [u8; 12] {
    let mut nonce = [0u8; 12];
    nonce[0..8].copy_from_slice(nonce_prefix);
    nonce[8..12].copy_from_slice(&chunk_index.to_be_bytes());
    nonce
}

fn build_aad(version: u8, chunk_index: u32, is_final: bool) -> [u8; 10] {
    let mut aad = [0u8; 10];
    aad[0..4].copy_from_slice(&TDV1_MAGIC);
    aad[4] = version;
    aad[5..9].copy_from_slice(&chunk_index.to_be_bytes());
    aad[9] = u8::from(is_final);
    aad
}

fn validate_chunk_size(chunk_size: u32) -> Result<(), DriveError> {
    if chunk_size == 0 {
        return Err(DriveError::InvalidInput(
            "vault chunk_size must be greater than zero".into(),
        ));
    }
    if chunk_size > MAX_CHUNK_SIZE {
        return Err(DriveError::InvalidInput(format!(
            "vault chunk_size exceeds maximum of {MAX_CHUNK_SIZE} bytes"
        )));
    }
    Ok(())
}

fn read_exact_or_eof<R: Read>(reader: &mut R, buf: &mut [u8]) -> io::Result<usize> {
    let mut filled = 0;
    while filled < buf.len() {
        match reader.read(&mut buf[filled..]) {
            Ok(0) => break,
            Ok(n) => filled += n,
            Err(ref e) if e.kind() == io::ErrorKind::Interrupted => continue,
            Err(e) => return Err(e),
        }
    }
    Ok(filled)
}
