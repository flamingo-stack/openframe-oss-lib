use std::sync::mpsc::{self, RecvTimeoutError};
use std::sync::LazyLock;
use std::thread;
use std::time::{Duration, Instant};

use chrono::{DateTime, Utc};
use windows::core::{ComInterface, Error, Result as ComResult, BSTR};
use windows::Win32::Foundation::{DECIMAL, RPC_E_CHANGED_MODE, VARIANT_FALSE, VARIANT_TRUE};
use windows::Win32::System::Com::{
    CoCreateInstance, CoInitializeEx, CoUninitialize, CLSCTX_ALL, COINIT_MULTITHREADED,
};
use windows::Win32::System::UpdateAgent::{
    iiRequiresExclusiveHandling, orcSucceeded, AutomaticUpdates, IAutomaticUpdates2,
    ICategoryCollection, IStringCollection, ISystemInformation, IUpdate, IUpdate2, IUpdate3,
    IUpdateHistoryEntry, IUpdateSearcher, IUpdateService2, IUpdateServiceManager2, IUpdateSession,
    SystemInformation, UpdateServiceManager, UpdateSession,
};
use windows::Win32::System::Variant::{VARIANT, VT_DATE};

use super::history_walk::{row_kind, walk_history, HistoryKeep, Kind, Row};
use super::model::{
    ApplicableSet, HistoryEntry, HistoryOperation, HistoryResult, HistoryWindow, InstallHistory,
    ReadError, Reading, RebootBehavior, ScanDates, UpdateCategory, UpdateService, UpdateType,
    WindowsUpdate, HISTORY_WINDOW,
};
use crate::utils::in_progress::InProgress;

const APPLICABLE_CRITERIA: &str = "IsInstalled=0 and IsHidden=0";
const OLE_EPOCH_UNIX_MILLIS: i64 = -2_209_161_600_000;
const HISTORY_SCAN_LIMIT: i32 = 5_000;
const TIMEOUT: Duration = Duration::from_secs(120);
const READER_POLL: Duration = Duration::from_millis(250);

/// Inventory reads: the hourly report and the install's gate.
static READER: LazyLock<InProgress> = LazyLock::new(InProgress::default);
/// History reads for update stability: kept apart, so they never make an inventory read fail.
static HISTORY_READER: LazyLock<InProgress> = LazyLock::new(InProgress::default);
/// Online searches: kept apart too.
static SEARCHER: LazyLock<InProgress> = LazyLock::new(InProgress::default);

pub(super) struct WuaReadings {
    pub(super) applicable: Reading<ApplicableSet>,
    pub(super) last_scan: Reading<ScanDates>,
    pub(super) history: Reading<HistoryWindow>,
    pub(super) reboot_required: Reading<bool>,
    pub(super) update_services: Reading<Vec<UpdateService>>,
}

impl WuaReadings {
    fn failed(error: ReadError) -> Self {
        Self {
            applicable: Err(error.clone()),
            last_scan: Err(error.clone()),
            history: Err(error.clone()),
            reboot_required: Err(error.clone()),
            update_services: Err(error),
        }
    }
}

impl ReadError {
    pub(super) fn com(step: &'static str) -> impl Fn(Error) -> Self {
        move |error| Self {
            step,
            hresult: Some(error.code().0),
            message: error.message().to_string(),
        }
    }
}

pub(super) struct ComApartment {
    initialized: bool,
}

impl ComApartment {
    pub(super) fn enter() -> Reading<Self> {
        match unsafe { CoInitializeEx(None, COINIT_MULTITHREADED) } {
            Ok(()) => Ok(Self { initialized: true }),
            Err(error) if error.code() == RPC_E_CHANGED_MODE => Ok(Self { initialized: false }),
            Err(error) => Err(ReadError::com("CoInitializeEx")(error)),
        }
    }
}

impl Drop for ComApartment {
    fn drop(&mut self) {
        if self.initialized {
            unsafe { CoUninitialize() };
        }
    }
}

pub(super) fn read() -> WuaReadings {
    on_reader_thread(
        &READER,
        "wua-inventory",
        read_in_apartment,
        WuaReadings::failed,
    )
}

/// Every install, uninstall and failure since `since`, for update stability.
pub fn read_history(since: DateTime<Utc>) -> Reading<InstallHistory> {
    on_reader_thread(
        &HISTORY_READER,
        "wua-history",
        move || {
            let _apartment = ComApartment::enter()?;
            let searcher = unsafe { searcher() }.map_err(ReadError::com("CreateUpdateSearcher"))?;
            unsafe { history_since(&searcher, since) }.map_err(ReadError::com("QueryHistory"))
        },
        Err,
    )
}

/// Asks Microsoft which updates apply, so that the next read knows them.
pub fn search_online() -> Reading<()> {
    on_reader_thread(
        &SEARCHER,
        "wua-search",
        || {
            let _apartment = ComApartment::enter()?;
            let found = unsafe {
                searcher().and_then(|searcher| {
                    searcher.SetOnline(VARIANT_TRUE)?;
                    applicable(&searcher)
                })
            }
            .map_err(ReadError::com("Search"))?;
            if found.search_succeeded {
                Ok(())
            } else {
                Err(ReadError {
                    step: "Search",
                    hresult: None,
                    message: "the search did not succeed".to_string(),
                })
            }
        },
        Err,
    )
}

/// One read per `guard` at a time, on its own thread, within `TIMEOUT`. A read already
/// running (the hourly report, or an install's gate) is waited for, up to `TIMEOUT`.
fn on_reader_thread<T: Send + 'static>(
    guard: &'static InProgress,
    name: &str,
    work: impl FnOnce() -> T + Send + 'static,
    failed: impl Fn(ReadError) -> T,
) -> T {
    let waited_from = Instant::now();
    while guard.view().is_active() {
        if waited_from.elapsed() >= TIMEOUT {
            return failed(ReadError {
                step: "WUA",
                hresult: None,
                message: "the previous read has not finished".to_string(),
            });
        }
        thread::sleep(READER_POLL);
    }
    let reading = guard.begin();
    let (sender, receiver) = mpsc::sync_channel(1);
    let spawned = thread::Builder::new().name(name.into()).spawn(move || {
        let read = work();
        drop(reading);
        let _ = sender.send(read);
    });
    if let Err(error) = spawned {
        return failed(ReadError::io("WUA thread", error));
    }
    let message = match receiver.recv_timeout(TIMEOUT) {
        Ok(read) => return read,
        Err(RecvTimeoutError::Timeout) => format!("no answer within {TIMEOUT:?}"),
        Err(RecvTimeoutError::Disconnected) => "reader thread ended without readings".to_string(),
    };
    failed(ReadError {
        step: "WUA",
        hresult: None,
        message,
    })
}

fn read_in_apartment() -> WuaReadings {
    let _apartment = match ComApartment::enter() {
        Ok(apartment) => apartment,
        Err(error) => return WuaReadings::failed(error),
    };
    let searcher = unsafe { searcher() }.map_err(ReadError::com("CreateUpdateSearcher"));
    let applicable = searcher
        .as_ref()
        .map_err(Clone::clone)
        .and_then(|searcher| unsafe { applicable(searcher) }.map_err(ReadError::com("Search")));
    let history = searcher
        .as_ref()
        .map_err(Clone::clone)
        .and_then(|searcher| {
            unsafe { history(searcher, Utc::now() - HISTORY_WINDOW) }
                .map_err(ReadError::com("QueryHistory"))
        });
    WuaReadings {
        applicable,
        last_scan: unsafe { last_scan() }.map_err(ReadError::com("AutomaticUpdates")),
        history,
        reboot_required: unsafe { reboot_required() }.map_err(ReadError::com("SystemInformation")),
        update_services: unsafe { update_services() }
            .map_err(ReadError::com("UpdateServiceManager")),
    }
}

unsafe fn searcher() -> ComResult<IUpdateSearcher> {
    let session: IUpdateSession = CoCreateInstance(&UpdateSession, None, CLSCTX_ALL)?;
    let searcher = session.CreateUpdateSearcher()?;
    searcher.SetOnline(VARIANT_FALSE)?;
    Ok(searcher)
}

unsafe fn applicable(searcher: &IUpdateSearcher) -> ComResult<ApplicableSet> {
    let started = Instant::now();
    let result = searcher.Search(&BSTR::from(APPLICABLE_CRITERIA))?;
    let search_duration_ms = started.elapsed().as_millis() as u64;
    let collection = result.Updates()?;
    let mut updates = Vec::new();
    for index in 0..collection.Count()? {
        updates.push(update(&collection.get_Item(index)?)?);
    }
    Ok(ApplicableSet {
        search_succeeded: result.ResultCode()? == orcSucceeded,
        search_duration_ms,
        updates,
    })
}

pub(super) unsafe fn update(update: &IUpdate) -> ComResult<WindowsUpdate> {
    let identity = update.Identity()?;
    let behavior = update.InstallationBehavior()?;
    let update2: IUpdate2 = update.cast()?;
    let update3: IUpdate3 = update.cast()?;
    let severity = update.MsrcSeverity()?.to_string();
    Ok(WindowsUpdate {
        update_id: identity.UpdateID()?.to_string(),
        revision: identity.RevisionNumber()?,
        title: update.Title()?.to_string(),
        kb_article_ids: strings(&update.KBArticleIDs()?)?,
        msrc_severity: (!severity.is_empty()).then_some(severity),
        categories: categories(&update.Categories()?)?,
        update_type: UpdateType::from_code(update.Type()?.0),
        deployment_action: update.DeploymentAction()?.0,
        browse_only: update3.BrowseOnly()?.as_bool(),
        auto_select_on_web_sites: update.AutoSelectOnWebSites()?.as_bool(),
        eula_accepted: update.EulaAccepted()?.as_bool(),
        can_request_user_input: behavior.CanRequestUserInput()?.as_bool(),
        is_uninstallable: update.IsUninstallable()?.as_bool(),
        is_downloaded: update.IsDownloaded()?.as_bool(),
        max_download_bytes: decimal_bytes(update.MaxDownloadSize()?),
        reboot_behavior: RebootBehavior::from_code(behavior.RebootBehavior()?.0),
        requires_exclusive_install: behavior.Impact()? == iiRequiresExclusiveHandling,
        reboot_required: update2.RebootRequired()?.as_bool(),
        last_deployment_change: ole_date(update.LastDeploymentChangeTime()?),
        cve_ids: strings(&update2.CveIDs()?)?,
    })
}

unsafe fn strings(collection: &IStringCollection) -> ComResult<Vec<String>> {
    (0..collection.Count()?)
        .map(|index| Ok(collection.get_Item(index)?.to_string()))
        .collect()
}

unsafe fn categories(collection: &ICategoryCollection) -> ComResult<Vec<UpdateCategory>> {
    (0..collection.Count()?)
        .map(|index| {
            let category = collection.get_Item(index)?;
            Ok(UpdateCategory {
                id: category.CategoryID()?.to_string(),
                name: category.Name()?.to_string(),
                kind: category.Type()?.to_string(),
            })
        })
        .collect()
}

/// Back to `oldest`, newest first, and on to the newest OS install when the window has none;
/// Defender definitions and blank entries are counted, not kept.
unsafe fn history(searcher: &IUpdateSearcher, oldest: DateTime<Utc>) -> ComResult<HistoryWindow> {
    let total_count = searcher.GetTotalHistoryCount()?;
    let mut keep = HistoryKeep::new(total_count, oldest);
    let reached_first = walk_history(
        total_count,
        HISTORY_SCAN_LIMIT,
        |start, count| history_page(searcher, start, count),
        |entry| Ok(keep.take(history_row(&entry)?)),
    )?;
    Ok(keep.finish(reached_first))
}

/// Back to `since`, newest first, for update stability; Defender definitions and blank entries
/// left out.
unsafe fn history_since(
    searcher: &IUpdateSearcher,
    since: DateTime<Utc>,
) -> ComResult<InstallHistory> {
    let mut entries = Vec::new();
    let mut passed_since = false;
    let reached_first = walk_history(
        searcher.GetTotalHistoryCount()?,
        HISTORY_SCAN_LIMIT,
        |start, count| history_page(searcher, start, count),
        |entry| {
            let Row::Entry(entry) = history_row(&entry)? else {
                return Ok(true);
            };
            if entry.date.is_some_and(|date| date < since) {
                passed_since = true;
                return Ok(false);
            }
            entries.push(entry);
            Ok(true)
        },
    )?;
    Ok(InstallHistory {
        entries,
        reaches_back: passed_since || reached_first,
    })
}

unsafe fn history_page(
    searcher: &IUpdateSearcher,
    start: i32,
    count: i32,
) -> ComResult<Vec<IUpdateHistoryEntry>> {
    let page = searcher.QueryHistory(start, count)?;
    (0..page.Count()?)
        .map(|index| page.get_Item(index))
        .collect()
}

unsafe fn history_row(entry: &IUpdateHistoryEntry) -> ComResult<Row> {
    let title = entry.Title()?.to_string();
    let operation = entry.Operation();
    let code = operation
        .as_ref()
        .map(|operation| operation.0)
        .map_err(|error| error.code().0);
    let operation = match row_kind(&title, code) {
        Ok(Kind::Definition) => return Ok(Row::Definition(entry.Date().ok().and_then(ole_date))),
        Ok(Kind::Unreadable) => return Ok(Row::Unreadable),
        Ok(Kind::Operation(operation)) => operation,
        Err(_) => return operation.map(|_| Row::Unreadable),
    };
    let identity = entry.UpdateIdentity()?;
    Ok(Row::Entry(HistoryEntry {
        date: ole_date(entry.Date()?),
        operation: HistoryOperation::from_code(operation),
        result: HistoryResult::from_code(entry.ResultCode()?.0),
        hresult: entry.HResult()?,
        update_id: identity.UpdateID()?.to_string(),
        revision: identity.RevisionNumber()?,
        title,
        client_application_id: entry.ClientApplicationID()?.to_string(),
    }))
}

unsafe fn last_scan() -> ComResult<ScanDates> {
    let updates: IAutomaticUpdates2 = CoCreateInstance(&AutomaticUpdates, None, CLSCTX_ALL)?;
    let results = updates.Results()?;
    Ok(ScanDates {
        last_search_success_at: variant_date(&results.LastSearchSuccessDate()?),
        last_installation_success_at: variant_date(&results.LastInstallationSuccessDate()?),
    })
}

unsafe fn reboot_required() -> ComResult<bool> {
    let info: ISystemInformation = CoCreateInstance(&SystemInformation, None, CLSCTX_ALL)?;
    Ok(info.RebootRequired()?.as_bool())
}

unsafe fn update_services() -> ComResult<Vec<UpdateService>> {
    let manager: IUpdateServiceManager2 =
        CoCreateInstance(&UpdateServiceManager, None, CLSCTX_ALL)?;
    let services = manager.Services()?;
    (0..services.Count()?)
        .map(|index| {
            let service = services.get_Item(index)?;
            let service2: IUpdateService2 = service.cast()?;
            Ok(UpdateService {
                service_id: service.ServiceID()?.to_string(),
                name: service.Name()?.to_string(),
                is_managed: service.IsManaged()?.as_bool(),
                is_registered_with_au: service.IsRegisteredWithAU()?.as_bool(),
                is_default_au_service: service2.IsDefaultAUService()?.as_bool(),
            })
        })
        .collect()
}

fn ole_date(days: f64) -> Option<DateTime<Utc>> {
    if !days.is_finite() || days <= 0.0 {
        return None;
    }
    DateTime::from_timestamp_millis((days * 86_400_000.0).round() as i64 + OLE_EPOCH_UNIX_MILLIS)
}

fn variant_date(value: &VARIANT) -> Option<DateTime<Utc>> {
    let inner = unsafe { &value.Anonymous.Anonymous };
    if inner.vt == VT_DATE {
        ole_date(unsafe { inner.Anonymous.date })
    } else {
        None
    }
}

fn decimal_bytes(value: DECIMAL) -> Option<u64> {
    let (scale, sign, low) = unsafe {
        (
            value.Anonymous1.Anonymous.scale,
            value.Anonymous1.Anonymous.sign,
            value.Anonymous2.Lo64,
        )
    };
    if sign != 0 {
        return None;
    }
    let mantissa = (u128::from(value.Hi32) << 64) | u128::from(low);
    u64::try_from(mantissa / 10u128.checked_pow(u32::from(scale))?).ok()
}

#[cfg(test)]
#[path = "wua_tests.rs"]
mod tests;
