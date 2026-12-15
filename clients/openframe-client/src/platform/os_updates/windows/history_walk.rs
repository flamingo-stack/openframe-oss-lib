use chrono::{DateTime, Utc};

use super::model::{is_os_install, HistoryEntry, HistoryWindow, DEFENDER_DEFINITIONS_KB};

/// WUA history is read newest first, this many entries at a time.
pub(super) const HISTORY_PAGE: i32 = 100;
/// The most entries the report keeps, besides the newest OS install before its window.
pub(super) const HISTORY_KEEP_LIMIT: usize = 200;
/// How many rows past the window are read for an OS install before it: a device that never had
/// one must not read its whole history every hour. Defender definitions come several times a day
/// and do not count.
const PAST_WINDOW_LIMIT: u32 = 500;
/// So many rows in a row before the window end it: fewer may be dated by a wrong clock.
const PAST_WINDOW_RUN: u32 = 20;
/// What a blank history row answers when asked for its operation (Server 2016):
/// `WU_E_UNEXPECTED`.
const WU_E_UNEXPECTED: i32 = 0x8024_0FFF_u32 as i32;
#[cfg(target_os = "windows")]
const _: () = assert!(WU_E_UNEXPECTED == windows::Win32::System::UpdateAgent::WU_E_UNEXPECTED.0);

/// One history row, as far as the reader cares.
pub(super) enum Row {
    Definition(Option<DateTime<Utc>>),
    /// A blank row Windows counts but cannot read: no date, title or update.
    Unreadable,
    Entry(HistoryEntry),
}

/// What a row is, before the rest of it is read.
#[derive(Debug, PartialEq, Eq)]
pub(super) enum Kind {
    Definition,
    Unreadable,
    Operation(i32),
}

/// What a row is, from its title and what Windows answered for its operation; any failure but
/// a blank row's is the read's failure (its HRESULT).
pub(super) fn row_kind(title: &str, operation: Result<i32, i32>) -> Result<Kind, i32> {
    if title.contains(DEFENDER_DEFINITIONS_KB) {
        return Ok(Kind::Definition);
    }
    match operation {
        Ok(operation) => Ok(Kind::Operation(operation)),
        Err(WU_E_UNEXPECTED) => Ok(Kind::Unreadable),
        Err(hresult) => Err(hresult),
    }
}

/// Walks the history newest first, page by page, until `scan_limit` entries, the first entry,
/// or `take` asks to stop. `true` when it reached the first entry.
pub(super) fn walk_history<E, X>(
    total: i32,
    scan_limit: i32,
    mut page: impl FnMut(i32, i32) -> Result<Vec<E>, X>,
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
            if !take(entry)? {
                return Ok(false);
            }
        }
    }
    Ok(start >= total)
}

/// What the report keeps of the history: every entry back to `oldest`, up to
/// `HISTORY_KEEP_LIMIT`, and the newest OS install even when it is older, so a device not
/// patched for months still reports its last OS install.
pub(super) struct HistoryKeep {
    oldest: DateTime<Utc>,
    window: HistoryWindow,
    os_install_kept: bool,
    /// The rows before the window since the last one inside it, and those of them that count
    /// toward `PAST_WINDOW_LIMIT`.
    past_run: u32,
    past_window: u32,
    cut: bool,
}

impl HistoryKeep {
    pub(super) fn new(total_count: i32, oldest: DateTime<Utc>) -> Self {
        Self {
            oldest,
            window: HistoryWindow {
                total_count,
                scanned: 0,
                dropped_definition_updates: 0,
                unreadable_entries: 0,
                complete: false,
                entries: Vec::new(),
            },
            os_install_kept: false,
            past_run: 0,
            past_window: 0,
            cut: false,
        }
    }

    /// `false` once nothing more is needed.
    pub(super) fn take(&mut self, row: Row) -> bool {
        self.window.scanned += 1;
        let date = match &row {
            Row::Definition(date) => *date,
            Row::Unreadable => None,
            Row::Entry(entry) => entry.date,
        };
        let inside = date.is_none_or(|date| date >= self.oldest);
        if inside && date.is_some() {
            if self.past_run > 0 {
                self.forget_past();
            }
        } else if !inside || self.past_run > 0 {
            self.past_run += 1;
            self.past_window += u32::from(!matches!(row, Row::Definition(_)));
        }
        match row {
            Row::Definition(_) => self.window.dropped_definition_updates += 1,
            Row::Unreadable => self.window.unreadable_entries += 1,
            Row::Entry(entry) => self.keep(entry, inside),
        }
        let found = self.os_install_kept && (self.past_run >= PAST_WINDOW_RUN || self.cut);
        !found && self.past_window < PAST_WINDOW_LIMIT
    }

    /// The rows before the window so far were dated by a wrong clock, an OS install among them too.
    fn forget_past(&mut self) {
        self.past_run = 0;
        self.past_window = 0;
        let oldest = self.oldest;
        let in_window = |entry: &HistoryEntry| entry.date.is_none_or(|date| date >= oldest);
        self.window.entries.retain(in_window);
        self.os_install_kept = self
            .window
            .entries
            .iter()
            .any(|entry| is_os_install(entry) && entry.date.is_some());
    }

    fn keep(&mut self, entry: HistoryEntry, inside: bool) {
        if self.window.entries.iter().any(|kept| same(kept, &entry)) {
            return;
        }
        // The report drops an install without a date, so it does not end the search for one.
        let os_install = is_os_install(&entry) && entry.date.is_some();
        let room = self.window.entries.len() < HISTORY_KEEP_LIMIT;
        self.cut |= inside && !room;
        if (inside && room) || (os_install && !self.os_install_kept) {
            self.os_install_kept |= os_install;
            self.window.entries.push(entry);
        }
    }

    /// `reached_first`: the walk read down to the first entry.
    pub(super) fn finish(mut self, reached_first: bool) -> HistoryWindow {
        self.window.complete = (self.past_run > 0 || reached_first) && !self.cut;
        self.window
    }
}

/// Rows inserted at the top between two pages shift the next page: the same row comes twice.
fn same(a: &HistoryEntry, b: &HistoryEntry) -> bool {
    a.update_id == b.update_id
        && a.revision == b.revision
        && a.date == b.date
        && a.operation == b.operation
}

#[cfg(test)]
#[path = "history_walk_tests.rs"]
mod tests;
