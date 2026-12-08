use chrono::{DateTime, SecondsFormat, Utc};
use windows::core::{w, Error, HSTRING};
use windows::Win32::Foundation::ERROR_NO_MORE_ITEMS;
use windows::Win32::System::EventLog::{
    EvtClose, EvtCreateRenderContext, EvtNext, EvtQuery, EvtQueryChannelPath,
    EvtQueryForwardDirection, EvtQueryReverseDirection, EvtRender, EvtRenderContextUser,
    EvtRenderContextValues, EvtRenderEventValues, EvtVarTypeFileTime, EvtVarTypeString, EVT_HANDLE,
    EVT_VARIANT,
};

use super::model::{Failures, ReadError, Reading};

const SYSTEM: &str = "System";
const APPLICATION: &str = "Application";
const BLUE_SCREEN: (&str, u32) = ("Microsoft-Windows-WER-SystemErrorReporting", 1001);
const UNEXPECTED_SHUTDOWN: (&str, u32) = ("Microsoft-Windows-Kernel-Power", 41);
/// Windows writes Kernel-Power 41 after a blue screen too, then with the bugcheck code.
const WITHOUT_BUGCHECK: &str = "*[EventData[Data[@Name='BugcheckCode']=0]]";
const APP_CRASH: (&str, u32) = ("Application Error", 1000);
/// A crash loop must not make one read unbounded; past it the oldest events are left out.
const MAX_EVENTS: usize = 10_000;
const BATCH: usize = 64;
/// A stopped or hung EventLog service must not hold the reader forever.
const NEXT_TIMEOUT_MS: u32 = 30_000;
const FILETIME_UNIX_EPOCH_SECS: i64 = 11_644_473_600;

type Events = Vec<(DateTime<Utc>, Option<String>)>;

/// Blocking.
pub fn read_failures(since: DateTime<Utc>) -> Failures {
    let since = since.to_rfc3339_opts(SecondsFormat::Millis, true);
    let blue_screens = newest(SYSTEM, &query(BLUE_SCREEN, None, &since), false);
    let unexpected_shutdowns = newest(
        SYSTEM,
        &query(UNEXPECTED_SHUTDOWN, Some(WITHOUT_BUGCHECK), &since),
        false,
    );
    let app_crashes = newest(APPLICATION, &query(APP_CRASH, None, &since), true);
    Failures {
        system_since: whole_since(SYSTEM, &[&blue_screens, &unexpected_shutdowns]),
        application_since: whole_since(APPLICATION, &[&app_crashes]),
        blue_screens: times(blue_screens),
        unexpected_shutdowns: times(unexpected_shutdowns),
        app_crashes: app_crashes.map(|events| events.into_iter().rev().collect()),
    }
}

fn query((provider, id): (&str, u32), data: Option<&str>, since: &str) -> String {
    let system = format!(
        "*[System[Provider[@Name='{provider}'] and EventID={id} and TimeCreated[@SystemTime>='{since}']]]"
    );
    match data {
        Some(data) => format!("{system} and {data}"),
        None => system,
    }
}

/// Up to `MAX_EVENTS` events, newest first, so a cap leaves out the oldest.
fn newest(log: &str, xpath: &str, with_program: bool) -> Reading<Events> {
    read(
        log,
        xpath,
        MAX_EVENTS,
        EvtQueryReverseDirection.0,
        with_program,
    )
}

fn times(events: Reading<Events>) -> Reading<Vec<DateTime<Utc>>> {
    events.map(|events| events.into_iter().rev().map(|(at, _)| at).collect())
}

fn whole_since(log: &str, counts: &[&Reading<Events>]) -> Reading<Option<DateTime<Utc>>> {
    let oldest = read(log, "*", 1, EvtQueryForwardDirection.0, false)?
        .first()
        .map(|(at, _)| *at);
    Ok(whole_from(oldest, counts))
}

/// The log's oldest event, moved later to the oldest kept event of any count the cap cut;
/// counts are newest first.
fn whole_from(oldest: Option<DateTime<Utc>>, counts: &[&Reading<Events>]) -> Option<DateTime<Utc>> {
    counts
        .iter()
        .filter_map(|count| count.as_ref().ok())
        .filter(|events| events.len() >= MAX_EVENTS)
        .filter_map(|events| events.last().map(|(at, _)| *at))
        .chain(oldest)
        .max()
}

/// An event log handle, closed when dropped.
struct Handle(EVT_HANDLE);

impl Drop for Handle {
    fn drop(&mut self) {
        let _ = unsafe { EvtClose(self.0) };
    }
}

/// The time, and the first event data when `with_program`, of up to `limit` events.
fn read(
    log: &str,
    xpath: &str,
    limit: usize,
    direction: u32,
    with_program: bool,
) -> Reading<Events> {
    let failed = |step: &'static str| {
        move |error: Error| ReadError {
            step,
            hresult: Some(error.code().0),
            message: error.message().to_string(),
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
        let data = Handle(
            EvtCreateRenderContext(None, EvtRenderContextUser.0)
                .map_err(failed("EvtCreateRenderContext"))?,
        );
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
            match EvtNext(results.0, &mut batch, NEXT_TIMEOUT_MS, 0, &mut returned) {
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
                let program = if with_program {
                    render(&data, event, |values| {
                        values
                            .first()
                            .filter(|value| value.Type == EvtVarTypeString.0 as u32)
                            .and_then(|value| value.Anonymous.StringVal.to_string().ok())
                            .filter(|program| !program.is_empty())
                    })
                    .map_err(failed("EvtRender"))?
                } else {
                    None
                };
                if let Some(at) = at {
                    events.push((at, program));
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
