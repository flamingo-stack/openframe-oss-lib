use std::sync::mpsc::{self, RecvTimeoutError};
use std::sync::LazyLock;
use std::thread;
use std::time::{Duration, Instant};

use chrono::{DateTime, Utc};
use windows::core::{ComInterface, Error, Result as ComResult, BSTR};
use windows::Win32::Foundation::{DECIMAL, RPC_E_CHANGED_MODE, VARIANT_FALSE};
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

use super::model::{
    ApplicableSet, HistoryEntry, HistoryOperation, HistoryResult, HistoryWindow, InstallHistory,
    ReadError, Reading, RebootBehavior, ScanDates, UpdateCategory, UpdateService, UpdateType,
    WindowsUpdate, DEFENDER_DEFINITIONS_KB,
};
use crate::utils::in_progress::InProgress;

const APPLICABLE_CRITERIA: &str = "IsInstalled=0 and IsHidden=0";
const OLE_EPOCH_UNIX_MILLIS: i64 = -2_209_161_600_000;
const HISTORY_SCAN_LIMIT: i32 = 500;
const HISTORY_KEEP_LIMIT: usize = 200;
const TIMEOUT: Duration = Duration::from_secs(120);

/// Inventory reads: the hourly report and the install's gate.
static READER: LazyLock<InProgress> = LazyLock::new(InProgress::default);
/// History reads for update stability: kept apart, so they never make an inventory read fail.
static HISTORY_READER: LazyLock<InProgress> = LazyLock::new(InProgress::default);
/// How far a history read for update stability may scan, whatever its date reaches.
const HISTORY_SINCE_SCAN_LIMIT: i32 = 5_000;
const HISTORY_PAGE: i32 = 200;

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

/// One read per `guard` at a time, on its own thread, within `TIMEOUT`.
fn on_reader_thread<T: Send + 'static>(
    guard: &'static InProgress,
    name: &str,
    work: impl FnOnce() -> T + Send + 'static,
    failed: impl Fn(ReadError) -> T,
) -> T {
    if guard.view().is_active() {
        return failed(ReadError {
            step: "WUA",
            hresult: None,
            message: "the previous read has not finished".to_string(),
        });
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
        .and_then(|searcher| unsafe { history(searcher) }.map_err(ReadError::com("QueryHistory")));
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

unsafe fn history(searcher: &IUpdateSearcher) -> ComResult<HistoryWindow> {
    let total_count = searcher.GetTotalHistoryCount()?;
    let mut window = HistoryWindow {
        total_count,
        scanned: 0,
        dropped_definition_updates: 0,
        entries: Vec::new(),
    };
    let requested = total_count.min(HISTORY_SCAN_LIMIT);
    if requested <= 0 {
        return Ok(window);
    }
    let entries = searcher.QueryHistory(0, requested)?;
    for index in 0..entries.Count()? {
        let entry = entries.get_Item(index)?;
        window.scanned += 1;
        let title = entry.Title()?.to_string();
        if title.contains(DEFENDER_DEFINITIONS_KB) {
            window.dropped_definition_updates += 1;
            continue;
        }
        if window.entries.len() >= HISTORY_KEEP_LIMIT {
            break;
        }
        window.entries.extend(history_entry(&entry, title)?);
    }
    Ok(window)
}

/// Newest first, page by page, until an entry is older than `since` or the scan limit is hit.
unsafe fn history_since(
    searcher: &IUpdateSearcher,
    since: DateTime<Utc>,
) -> ComResult<InstallHistory> {
    let total = searcher
        .GetTotalHistoryCount()?
        .min(HISTORY_SINCE_SCAN_LIMIT);
    let mut history = InstallHistory {
        entries: Vec::new(),
        reaches_back: false,
    };
    let mut start = 0;
    while start < total {
        let page = searcher.QueryHistory(start, HISTORY_PAGE.min(total - start))?;
        let count = page.Count()?;
        if count <= 0 {
            break;
        }
        for index in 0..count {
            let entry = page.get_Item(index)?;
            if ole_date(entry.Date()?).is_some_and(|date| date < since) {
                history.reaches_back = true;
                return Ok(history);
            }
            let title = entry.Title()?.to_string();
            if !title.contains(DEFENDER_DEFINITIONS_KB) {
                history.entries.extend(history_entry(&entry, title)?);
            }
        }
        start += count;
    }
    history.reaches_back = start >= searcher.GetTotalHistoryCount()?;
    Ok(history)
}

/// `None` for a blank entry: Windows counts some with no date, title or update, whose operation
/// it cannot read (Server 2016, `WU_E_UNEXPECTED`).
unsafe fn history_entry(
    entry: &IUpdateHistoryEntry,
    title: String,
) -> ComResult<Option<HistoryEntry>> {
    let Ok(operation) = entry.Operation() else {
        return Ok(None);
    };
    let identity = entry.UpdateIdentity()?;
    Ok(Some(HistoryEntry {
        date: ole_date(entry.Date()?),
        operation: HistoryOperation::from_code(operation.0),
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
