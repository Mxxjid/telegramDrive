//! 4 KiB-aligned byte-range planning and slicing for Telegram `upload.getFile`.

use std::future::Future;

use crate::error::DriveError;

/// Telegram MTProto requires `upload.getFile` offsets and limits to align on 4 KiB boundaries.
pub const MTPROTO_OFFSET_ALIGNMENT: u64 = 4 * 1024;

/// Maximum per-request chunk size used by `grammers` (512 KiB).
pub const MTPROTO_MAX_CHUNK_SIZE: u64 = 512 * 1024;

/// Single aligned `upload.getFile` request and the slice window to retain from its response.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct AlignedRequest {
    /// Aligned start offset in the remote file (always a multiple of 4 KiB).
    pub offset: u64,
    /// Aligned byte limit to request (multiple of 4 KiB, `<= max_chunk_size`).
    pub limit: u64,
    /// Number of leading bytes to discard from the returned chunk.
    pub trim_start: usize,
    /// Maximum number of bytes to retain starting at `trim_start`.
    pub take_len: usize,
}

/// Converts an arbitrary byte range `[offset, offset + limit)` into aligned MTProto requests.
pub fn plan_aligned_requests(
    offset: u64,
    limit: u64,
    max_chunk_size: u64,
) -> Result<Vec<AlignedRequest>, DriveError> {
    if limit == 0 {
        return Ok(Vec::new());
    }
    if max_chunk_size < MTPROTO_OFFSET_ALIGNMENT || max_chunk_size % MTPROTO_OFFSET_ALIGNMENT != 0 {
        return Err(DriveError::InvalidInput(
            "max_chunk_size must be a positive multiple of 4096 bytes".into(),
        ));
    }

    let end = offset
        .checked_add(limit)
        .ok_or_else(|| DriveError::InvalidInput("byte range overflow".into()))?;

    let mut plan = Vec::new();
    let mut cursor = offset;

    while cursor < end {
        let aligned_offset = (cursor / MTPROTO_OFFSET_ALIGNMENT) * MTPROTO_OFFSET_ALIGNMENT;
        let trim_start_u64 = cursor - aligned_offset;
        let remaining = end - cursor;
        let span_needed = trim_start_u64.saturating_add(remaining);

        let aligned_needed = span_needed
            .div_ceil(MTPROTO_OFFSET_ALIGNMENT)
            .saturating_mul(MTPROTO_OFFSET_ALIGNMENT);
        let req_limit = aligned_needed.min(max_chunk_size);

        let available = req_limit - trim_start_u64;
        let take_len_u64 = remaining.min(available);

        plan.push(AlignedRequest {
            offset: aligned_offset,
            limit: req_limit,
            trim_start: usize::try_from(trim_start_u64)
                .map_err(|_| DriveError::InvalidInput("trim_start exceeds usize".into()))?,
            take_len: usize::try_from(take_len_u64)
                .map_err(|_| DriveError::InvalidInput("take_len exceeds usize".into()))?,
        });

        cursor += take_len_u64;
    }

    Ok(plan)
}

/// Executes an aligned sequence of fetches and returns the exact requested byte slice.
///
/// Stops cleanly when a fetched chunk hits EOF before filling the requested window.
pub async fn fetch_aligned_range<F, Fut>(
    offset: u64,
    limit: u64,
    max_chunk_size: u64,
    mut fetch: F,
) -> Result<Vec<u8>, DriveError>
where
    F: FnMut(u64, u64) -> Fut,
    Fut: Future<Output = Result<Vec<u8>, DriveError>>,
{
    let requests = plan_aligned_requests(offset, limit, max_chunk_size)?;
    if requests.is_empty() {
        return Ok(Vec::new());
    }

    let capacity = usize::try_from(limit).unwrap_or(0);
    let mut out = Vec::with_capacity(capacity);

    for req in requests {
        let chunk = fetch(req.offset, req.limit).await?;
        if chunk.len() <= req.trim_start {
            break;
        }
        let max_end = req.trim_start.saturating_add(req.take_len);
        let slice_end = chunk.len().min(max_end);
        let copied = slice_end - req.trim_start;
        out.extend_from_slice(&chunk[req.trim_start..slice_end]);

        if copied < req.take_len || (chunk.len() as u64) < req.limit {
            break;
        }
    }

    Ok(out)
}
