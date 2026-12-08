use chrono::{DateTime, Utc};

/// WUA history is read newest first, this many entries at a time.
pub(super) const HISTORY_PAGE: i32 = 100;

/// Walks the history newest first, page by page, until an entry dated before `oldest`,
/// `scan_limit` entries, the first entry, or `take` asks to stop. An entry without a date does
/// not stop the walk. `true` when nothing older than `oldest` is missing.
pub(super) fn walk_history<E, X>(
    total: i32,
    scan_limit: i32,
    oldest: DateTime<Utc>,
    mut page: impl FnMut(i32, i32) -> Result<Vec<E>, X>,
    date: impl Fn(&E) -> Option<DateTime<Utc>>,
    mut take: impl FnMut(E) -> Result<bool, X>,
) -> Result<bool, X> {
    let end = total.min(scan_limit);
    let mut start = 0;
    while start < end {
        let entries = page(start, HISTORY_PAGE.min(end - start))?;
        if entries.is_empty() {
            break;
        }
        start += entries.len() as i32;
        for entry in entries {
            if date(&entry).is_some_and(|date| date < oldest) {
                return Ok(true);
            }
            if !take(entry)? {
                return Ok(false);
            }
        }
    }
    Ok(start >= total)
}

#[cfg(test)]
#[path = "history_walk_tests.rs"]
mod tests;
