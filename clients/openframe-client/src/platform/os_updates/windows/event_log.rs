use std::time::{Duration, Instant};

use chrono::{DateTime, SecondsFormat, Utc};
use windows::core::{w, Error, HSTRING};
use windows::Win32::Foundation::{ERROR_NO_MORE_ITEMS, ERROR_TIMEOUT};
use windows::Win32::System::EventLog::{
    EvtClose, EvtCreateRenderContext, EvtNext, EvtQuery, EvtQueryChannelPath,
    EvtQueryForwardDirection, EvtQueryReverseDirection, EvtRender, EvtRenderContextUser,
    EvtRenderContextValues, EvtRenderEventValues, EvtVarTypeFileTime, EvtVarTypeString,
    EvtVarTypeUInt32, EVT_HANDLE, EVT_VARIANT,
};

use super::model::{split_crashes, Failures, ReadError, Reading};

const SYSTEM: &str = "System";
const APPLICATION: &str = "Application";
/// Written when a blue screen left a crash dump.
const BUGCHECK_REPORT: (&str, u32) = ("Microsoft-Windows-WER-SystemErrorReporting", 1001);
/// Written on the boot after any unclean stop; its BugcheckCode is not 0 after a blue screen.
const POWER_LOSS: (&str, u32) = ("Microsoft-Windows-Kernel-Power", 41);
const APP_CRASH: (&str, u32) = ("Application Error", 1000);
/// A crash loop must not make one read unbounded; past it the oldest events are left out.
const MAX_EVENTS: usize = 1_000;
const BATCH: usize = 64;
const FILETIME_UNIX_EPOCH_SECS: i64 = 11_644_473_600;

/// Events newest first: the time, and what the event says when it was asked for.
type Events<T> = Vec<(DateTime<Utc>, Option<T>)>;

/// Blocking, for about `limit`, half of it for each log: what is not read by then is an error of its
/// own list.
pub fn read_failures(since: DateTime<Utc>, limit: Duration) -> Failures {
    let since = since.to_rfc3339_opts(SecondsFormat::Millis, true);
    let until = Instant::now() + limit / 2;
    let system_oldest = oldest(SYSTEM, until);
    let power_losses = newest(
        SYSTEM,
        &query(POWER_LOSS, &since),
        Detail::BugcheckCode,
        until,
    );
    let bugcheck_reports = newest(
        SYSTEM,
        &query(BUGCHECK_REPORT, &since),
        Detail::Nothing,
        until,
    );
    let system_since = system_oldest
        .map(|oldest| whole_from(oldest, &[capped(&power_losses), capped(&bugcheck_reports)]));
    let until = Instant::now() + limit / 2;
    let application_oldest = oldest(APPLICATION, until);
    let app_crashes = newest(
        APPLICATION,
        &query(APP_CRASH, &since),
        Detail::Program,
        until,
    );
    let application_since =
        application_oldest.map(|oldest| whole_from(oldest, &[capped(&app_crashes)]));
    let losses: Reading<Vec<(DateTime<Utc>, Option<u32>)>> = power_losses.map(|events| {
        events
            .into_iter()
            .rev()
            .map(|(at, code)| (at, code.as_ref().and_then(Value::number)))
            .collect()
    });
    let reports: Reading<Vec<DateTime<Utc>>> =
        bugcheck_reports.map(|events| events.into_iter().rev().map(|(at, _)| at).collect());
    let (blue_screens, unexpected_shutdowns) = match (&losses, reports) {
        (Ok(losses), Ok(reports)) => {
            let (blue_screens, shutdowns) = split_crashes(losses, &reports);
            (Ok(blue_screens), Ok(shutdowns))
        }
        (Err(error), _) => (Err(error.clone()), Err(error.clone())),
        (_, Err(error)) => (Err(error.clone()), Err(error)),
    };
    Failures {
        system_since,
        application_since,
        blue_screens,
        unexpected_shutdowns,
        app_crashes: app_crashes.map(|events| {
            events
                .into_iter()
                .rev()
                .map(|(at, program)| (at, program.and_then(|program| program.into_string())))
                .collect()
        }),
    }
}

fn query((provider, id): (&str, u32), since: &str) -> String {
    format!(
        "*[System[Provider[@Name='{provider}'] and EventID={id} and TimeCreated[@SystemTime>='{since}']]]"
    )
}

/// What `read` takes from each event besides its time.
#[derive(Clone, Copy)]
enum Detail {
    Nothing,
    /// The first event data: the crashed program of Application Error 1000.
    Program,
    /// Kernel-Power 41's BugcheckCode.
    BugcheckCode,
}

/// A detail as read.
enum Value {
    Text(String),
    Number(u32),
}

impl Value {
    fn into_string(self) -> Option<String> {
        match self {
            Value::Text(text) => Some(text),
            Value::Number(_) => None,
        }
    }

    fn number(&self) -> Option<u32> {
        match self {
            Value::Number(number) => Some(*number),
            Value::Text(_) => None,
        }
    }
}

/// Up to `MAX_EVENTS` events, newest first, so a cap leaves out the oldest.
fn newest(log: &str, xpath: &str, detail: Detail, until: Instant) -> Reading<Events<Value>> {
    read(
        log,
        xpath,
        MAX_EVENTS,
        EvtQueryReverseDirection.0,
        detail,
        until,
    )
}

/// The oldest kept event of a count the cap cut.
fn capped<T>(events: &Reading<Events<T>>) -> Option<DateTime<Utc>> {
    events
        .as_ref()
        .ok()
        .filter(|events| events.len() >= MAX_EVENTS)
        .and_then(|events| events.last().map(|(at, _)| *at))
}

/// The time of the log's oldest event.
fn oldest(log: &str, until: Instant) -> Reading<Option<DateTime<Utc>>> {
    let events = read(
        log,
        "*",
        1,
        EvtQueryForwardDirection.0,
        Detail::Nothing,
        until,
    )?;
    Ok(events.first().map(|(at, _)| *at))
}

/// The log's oldest event, moved later to the oldest kept event of any count the cap cut.
fn whole_from(
    oldest: Option<DateTime<Utc>>,
    capped: &[Option<DateTime<Utc>>],
) -> Option<DateTime<Utc>> {
    capped.iter().flatten().copied().chain(oldest).max()
}

/// An event log handle, closed when dropped.
struct Handle(EVT_HANDLE);

impl Drop for Handle {
    fn drop(&mut self) {
        let _ = unsafe { EvtClose(self.0) };
    }
}

/// The time, and `detail`, of up to `limit` events.
fn read(
    log: &str,
    xpath: &str,
    limit: usize,
    direction: u32,
    detail: Detail,
    until: Instant,
) -> Reading<Events<Value>> {
    let failed = |step: &'static str| {
        move |error: Error| ReadError {
            step,
            hresult: Some(error.code().0),
            message: std::io::Error::from_raw_os_error(error.code().0).to_string(),
        }
    };
    unsafe {
        let time = Handle(
            EvtCreateRenderContext(
                Some(&[w!("Event/System/TimeCreated/@SystemTime")]),
                EvtRenderContextValues.0,
            )
            .map_err(failed("EvtCreateRenderContext"))?,
        );
        let data = match detail {
            Detail::Nothing => None,
            Detail::Program => Some(EvtCreateRenderContext(None, EvtRenderContextUser.0)),
            Detail::BugcheckCode => Some(EvtCreateRenderContext(
                Some(&[w!("Event/EventData/Data[@Name='BugcheckCode']")]),
                EvtRenderContextValues.0,
            )),
        }
        .transpose()
        .map_err(failed("EvtCreateRenderContext"))?
        .map(Handle);
        let results = Handle(
            EvtQuery(
                EVT_HANDLE::default(),
                &HSTRING::from(log),
                &HSTRING::from(xpath),
                EvtQueryChannelPath.0 | direction,
            )
            .map_err(failed("EvtQuery"))?,
        );
        let mut events = Vec::new();
        while events.len() < limit {
            let mut batch = [0isize; BATCH];
            let mut returned = 0u32;
            // Only this call looks through the log, so only it can take long.
            let left = until.saturating_duration_since(Instant::now());
            if left.is_zero() {
                return Err(failed("EvtNext")(ERROR_TIMEOUT.into()));
            }
            let left = u32::try_from(left.as_millis()).unwrap_or(u32::MAX - 1);
            match EvtNext(results.0, &mut batch, left, 0, &mut returned) {
                Ok(()) if returned == 0 => break,
                Ok(()) => {}
                Err(error) if error.code() == ERROR_NO_MORE_ITEMS.to_hresult() => break,
                Err(error) => return Err(failed("EvtNext")(error)),
            }
            let handles: Vec<Handle> = batch[..returned as usize]
                .iter()
                .map(|raw| Handle(EVT_HANDLE(*raw)))
                .collect();
            for event in handles.iter().take(limit - events.len()) {
                let at = render(&time, event, |values| {
                    values
                        .first()
                        .filter(|value| value.Type == EvtVarTypeFileTime.0 as u32)
                        .and_then(|value| filetime(value.Anonymous.FileTimeVal))
                })
                .map_err(failed("EvtRender"))?;
                let value = match &data {
                    None => None,
                    Some(data) => render(data, event, |values| {
                        let value = values.first()?;
                        if value.Type == EvtVarTypeString.0 as u32 {
                            let text = value.Anonymous.StringVal.to_string().ok()?;
                            (!text.is_empty()).then_some(Value::Text(text))
                        } else if value.Type == EvtVarTypeUInt32.0 as u32 {
                            Some(Value::Number(value.Anonymous.UInt32Val))
                        } else {
                            None
                        }
                    })
                    .map_err(failed("EvtRender"))?,
                };
                if let Some(at) = at {
                    events.push((at, value));
                }
            }
        }
        Ok(events)
    }
}

/// Renders the event's values in `context` and reads them while the buffer lives.
unsafe fn render<T>(
    context: &Handle,
    event: &Handle,
    read: impl FnOnce(&[EVT_VARIANT]) -> Option<T>,
) -> windows::core::Result<Option<T>> {
    let mut used = 0u32;
    let mut count = 0u32;
    let _ = EvtRender(
        context.0,
        event.0,
        EvtRenderEventValues.0,
        0,
        None,
        &mut used,
        &mut count,
    );
    let mut buffer = vec![0u64; (used as usize).div_ceil(8).max(1)];
    EvtRender(
        context.0,
        event.0,
        EvtRenderEventValues.0,
        (buffer.len() * 8) as u32,
        Some(buffer.as_mut_ptr().cast()),
        &mut used,
        &mut count,
    )?;
    let values = std::slice::from_raw_parts(buffer.as_ptr().cast::<EVT_VARIANT>(), count as usize);
    Ok(read(values))
}

fn filetime(ticks: u64) -> Option<DateTime<Utc>> {
    let secs = i64::try_from(ticks / 10_000_000).ok()? - FILETIME_UNIX_EPOCH_SECS;
    let nanos = (ticks % 10_000_000) as u32 * 100;
    DateTime::from_timestamp(secs, nanos)
}

#[cfg(test)]
#[path = "event_log_tests.rs"]
mod tests;
