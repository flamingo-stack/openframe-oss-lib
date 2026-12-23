use std::collections::{BTreeMap, HashSet};
use std::fmt;
use std::hash::{Hash, Hasher};
use std::str::FromStr;

use chrono::{DateTime, TimeDelta, Utc};
use serde::{Deserialize, Serialize};

pub use crate::platform::mdm_enrollment::MdmEnrollment;

pub(super) const WINDOWS_11_FIRST_BUILD: u32 = 22000;
pub(super) const DOMAIN_CONTROLLER: &str = "LanmanNT";
pub(super) const WORKSTATION: &str = "WinNT";
pub(super) const SERVER: &str = "ServerNT";
/// How far back the report sends finished updates; the backend keeps them as long.
pub const HISTORY_WINDOW: TimeDelta = TimeDelta::days(90);
pub const DEFENDER_DEFINITIONS_KB: &str = "2267602";
pub const DEFENDER_PLATFORM_KB: &str = "4052623";
pub const MALICIOUS_SOFTWARE_REMOVAL_KB: &str = "890830";
pub const SECURITY_PLATFORM_KB: &str = "5007651";
pub const DEFENDER_ENDPOINT_KB: &str = "5005292";
/// Products Windows Update also updates, as its titles name them in every language. Not "names
/// Windows": the titles of Windows Server and of newer Windows updates do not.
const OTHER_PRODUCTS: [&str; 17] = [
    ".NET",
    "Exchange Server",
    "Microsoft Office",
    "Microsoft Access",
    "Microsoft Excel",
    "Microsoft OneNote",
    "Microsoft Outlook",
    "Microsoft PowerPoint",
    "Microsoft Project",
    "Microsoft Publisher",
    "Microsoft Visio",
    "Microsoft Word",
    "SharePoint",
    "Skype for Business",
    "SQL Server",
    "Visual C++",
    "Visual Studio",
];
const DEFINITION_UPDATES: &str = "e0789628-ce08-4437-be74-2495b842f43b";
const UPGRADES: &str = "3689bdc8-b205-4af4-8d4a-a63924c5e9d5";

pub type Reading<T> = Result<T, ReadError>;

/// `<updateId>:<revision>`, as the report sends it; compared ignoring ASCII case.
#[derive(Debug, Clone)]
pub struct UpdateId {
    text: String,
    revision: i32,
}

#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
#[error("not an update id of the form <guid>:<revision>: {0:?}")]
pub struct InvalidUpdateId(pub String);

impl UpdateId {
    pub fn new(update_id: &str, revision: i32) -> Self {
        Self {
            text: format!("{update_id}:{revision}"),
            revision,
        }
    }

    pub fn update_id(&self) -> &str {
        self.text
            .rsplit_once(':')
            .map_or(self.text.as_str(), |(id, _)| id)
    }

    pub fn revision(&self) -> i32 {
        self.revision
    }
}

impl FromStr for UpdateId {
    type Err = InvalidUpdateId;

    fn from_str(text: &str) -> Result<Self, Self::Err> {
        let invalid = || InvalidUpdateId(text.to_string());
        let (guid, revision) = text.split_once(':').ok_or_else(invalid)?;
        let is_guid = guid.len() == 36
            && guid.char_indices().all(|(index, c)| match index {
                8 | 13 | 18 | 23 => c == '-',
                _ => c.is_ascii_hexdigit(),
            });
        let canonical = revision == "0" || !revision.starts_with('0');
        if !is_guid
            || revision.is_empty()
            || !canonical
            || !revision.bytes().all(|b| b.is_ascii_digit())
        {
            return Err(invalid());
        }
        let revision = revision.parse().map_err(|_| invalid())?;
        Ok(Self {
            text: text.to_string(),
            revision,
        })
    }
}

/// One WUA search for every id, in any state: `UpdateID='..' and RevisionNumber=N or ...`.
/// `and` binds before `or`; the ids are parsed, so nothing else reaches the criteria.
pub fn search_criteria(ids: &[UpdateId]) -> String {
    ids.iter()
        .map(|id| {
            format!(
                "UpdateID='{}' and RevisionNumber={}",
                id.update_id(),
                id.revision()
            )
        })
        .collect::<Vec<_>>()
        .join(" or ")
}

impl fmt::Display for UpdateId {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.text)
    }
}

impl PartialEq for UpdateId {
    fn eq(&self, other: &Self) -> bool {
        self.text.eq_ignore_ascii_case(&other.text)
    }
}

impl Eq for UpdateId {}

impl Hash for UpdateId {
    fn hash<H: Hasher>(&self, state: &mut H) {
        self.text.to_ascii_lowercase().hash(state);
    }
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ReadError {
    pub step: &'static str,
    pub hresult: Option<i32>,
    pub message: String,
}

/// `HRESULT_FROM_WIN32(WAIT_TIMEOUT)`: a read the agent gave up on.
pub const TIMED_OUT: i32 = 0x8007_0102_u32 as i32;

/// `HRESULT_FROM_WIN32(ERROR_SHUTDOWN_IN_PROGRESS)`: Windows shuts down for minutes while it has
/// updates to apply, and the agent still runs.
pub const SHUTTING_DOWN: i32 = 0x8007_045B_u32 as i32;

impl ReadError {
    pub fn unanswered(&self) -> bool {
        self.hresult == Some(TIMED_OUT)
    }
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct WindowsInventory {
    pub read_at: DateTime<Utc>,
    pub read_duration_ms: u64,
    pub system: Reading<SystemFacts>,
    pub applicable: Reading<ApplicableSet>,
    pub last_scan: Reading<ScanDates>,
    pub history: Reading<HistoryWindow>,
    pub reboot: RebootSignals,
    pub reboot_pending: RebootPending,
    pub management: ManagementSignals,
    pub defender: Reading<Option<DefenderFacts>>,
    pub bitlocker: Reading<Option<BitLockerFacts>>,
    pub write_filter: Reading<Option<WriteFilterFacts>>,
    /// When the agent last ended a user's pause, since it started.
    pub pause_lifted_at: Option<DateTime<Utc>>,
}

impl WindowsInventory {
    /// Until when a user paused updates in Settings: Windows offers none meanwhile.
    pub fn paused_until(&self) -> Option<DateTime<Utc>> {
        let settings = self.management.wu_ux_settings.as_ref().ok()?.as_ref()?;
        ["PauseUpdatesExpiryTime", "PauseQualityUpdatesEndTime"]
            .iter()
            .filter_map(|name| match settings.get(*name)? {
                RegValue::Text(text) => text.parse::<DateTime<Utc>>().ok(),
                _ => None,
            })
            .max()
            .filter(|until| *until > self.read_at)
    }
}

impl WindowsInventory {
    /// Windows shuts down: what it answers says nothing of the device.
    pub fn shutting_down(&self) -> bool {
        self.unread()
            .into_iter()
            .chain(self.applicable.as_ref().err())
            .chain(self.last_scan.as_ref().err())
            .any(|error| error.hresult == Some(SHUTTING_DOWN))
    }

    /// Why the readings the gate decides by could not be made: one is enough for it to refuse.
    pub fn unread(&self) -> Vec<&ReadError> {
        let (management, reboot) = (&self.management, &self.reboot);
        let domain_decides = matches!(
            &management.wu_au_policy,
            Ok(Some(values)) if domain_may_set(values)
        );
        [
            self.system.as_ref().err(),
            self.write_filter.as_ref().err(),
            self.bitlocker.as_ref().err(),
            management.wu_policy.as_ref().err(),
            management.wu_au_policy.as_ref().err(),
            management
                .domain_sets_updates
                .as_ref()
                .err()
                .filter(|_| domain_decides),
            management.mdm_update_policies.as_ref().err(),
            management.mdm_enrollments.as_ref().err(),
            management.config_mgr_client.as_ref().err(),
            management.service_start_types.as_ref().err(),
            management.update_services.as_ref().err(),
            reboot.wua_reboot_required.as_ref().err(),
            reboot.wu_reboot_required_key.as_ref().err(),
            reboot.cbs_reboot_pending.as_ref().err(),
            reboot.cbs_reboot_in_progress.as_ref().err(),
        ]
        .into_iter()
        .flatten()
        .collect()
    }
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SystemFacts {
    pub product_name: Option<String>,
    pub edition_id: String,
    pub composition_edition_id: Option<String>,
    pub display_version: Option<String>,
    pub release_id: Option<String>,
    pub current_build: String,
    pub ubr: Option<u32>,
    pub installation_type: String,
    pub product_type: String,
    pub native_architecture: Option<Architecture>,
    pub cluster_node: bool,
}

impl SystemFacts {
    pub fn is_domain_controller(&self) -> bool {
        self.product_type == DOMAIN_CONTROLLER
    }

    /// `ServerNT` covers Windows multi-session too. `None` for a product type Windows does not
    /// write.
    pub fn is_server(&self) -> Option<bool> {
        match self.product_type.as_str() {
            WORKSTATION => Some(false),
            SERVER | DOMAIN_CONTROLLER => Some(true),
            _ => None,
        }
    }

    pub fn os_name(&self) -> Option<String> {
        let product_name = self.product_name.as_deref()?;
        let build = self.current_build.parse::<u32>().ok()?;
        match product_name.strip_prefix("Windows 10") {
            Some(edition) if build >= WINDOWS_11_FIRST_BUILD => {
                Some(format!("Windows 11{edition}"))
            }
            _ => Some(product_name.to_string()),
        }
    }
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ApplicableSet {
    pub search_succeeded: bool,
    pub search_duration_ms: u64,
    pub updates: Vec<WindowsUpdate>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct WindowsUpdate {
    pub update_id: String,
    pub revision: i32,
    pub title: String,
    pub kb_article_ids: Vec<String>,
    pub msrc_severity: Option<String>,
    pub categories: Vec<UpdateCategory>,
    pub update_type: Option<UpdateType>,
    pub deployment_action: i32,
    pub browse_only: bool,
    pub auto_select_on_web_sites: bool,
    pub eula_accepted: bool,
    pub can_request_user_input: bool,
    pub is_uninstallable: bool,
    pub is_downloaded: bool,
    pub max_download_bytes: Option<u64>,
    pub reboot_behavior: Option<RebootBehavior>,
    pub requires_exclusive_install: bool,
    pub reboot_required: bool,
    pub last_deployment_change: Option<DateTime<Utc>>,
    pub cve_ids: Vec<String>,
}

impl WindowsUpdate {
    pub fn is_definition(&self) -> bool {
        self.in_category(DEFINITION_UPDATES)
            || self
                .kb_article_ids
                .iter()
                .any(|kb| [DEFENDER_DEFINITIONS_KB, DEFENDER_PLATFORM_KB].contains(&kb.as_str()))
    }

    pub fn is_upgrade(&self) -> bool {
        self.in_category(UPGRADES)
    }

    fn in_category(&self, id: &str) -> bool {
        self.categories
            .iter()
            .any(|category| category.id.eq_ignore_ascii_case(id))
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
pub enum Architecture {
    #[serde(rename = "X86_64")]
    X86_64,
    #[serde(rename = "ARM64")]
    Arm64,
}

impl Architecture {
    pub fn from_registry(name: &str) -> Option<Self> {
        match name {
            "AMD64" => Some(Self::X86_64),
            "ARM64" => Some(Self::Arm64),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum UpdateType {
    Software,
    Driver,
}

impl UpdateType {
    pub fn from_code(code: i32) -> Option<Self> {
        match code {
            1 => Some(Self::Software),
            2 => Some(Self::Driver),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum RebootBehavior {
    Never,
    MayRequire,
    Always,
}

impl RebootBehavior {
    pub fn from_code(code: i32) -> Option<Self> {
        match code {
            0 => Some(Self::Never),
            1 => Some(Self::Always),
            2 => Some(Self::MayRequire),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum HistoryOperation {
    Install,
    Uninstall,
}

impl HistoryOperation {
    pub fn from_code(code: i32) -> Option<Self> {
        match code {
            1 => Some(Self::Install),
            2 => Some(Self::Uninstall),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum HistoryResult {
    Succeeded,
    SucceededWithErrors,
    Failed,
    Aborted,
}

impl HistoryResult {
    pub fn from_code(code: i32) -> Option<Self> {
        match code {
            2 => Some(Self::Succeeded),
            3 => Some(Self::SucceededWithErrors),
            4 => Some(Self::Failed),
            5 => Some(Self::Aborted),
            _ => None,
        }
    }
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateCategory {
    pub id: String,
    pub name: String,
    pub kind: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ScanDates {
    pub last_search_success_at: Option<DateTime<Utc>>,
    pub last_installation_success_at: Option<DateTime<Utc>>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct HistoryWindow {
    pub total_count: i32,
    pub scanned: u32,
    pub dropped_definition_updates: u32,
    /// Blank entries Windows counts but cannot read (Server 2016).
    pub unreadable_entries: u32,
    /// Nothing inside the window was left out: the read passed its start or the first entry,
    /// and the keep limit cut nothing.
    pub complete: bool,
    /// Newest first: the window, then the newest OS install before it when the window has none.
    pub entries: Vec<HistoryEntry>,
}

#[derive(Debug, Clone)]
pub struct StabilitySignals {
    pub read_at: DateTime<Utc>,
    /// Since `HISTORY_WINDOW` before the read, as the install history.
    pub failures: Failures,
    /// Windows' own rating of the device, 1 to 10; `None` when it keeps none.
    pub reliability_index: Reading<Option<f64>>,
    /// When Windows last started.
    pub booted_at: Reading<DateTime<Utc>>,
}

impl StabilitySignals {
    /// Why the parts that could not be read could not be.
    pub fn unread(&self) -> Vec<&ReadError> {
        let failures = &self.failures;
        [
            failures.blue_screens.as_ref().err(),
            failures.unexpected_shutdowns.as_ref().err(),
            failures.app_crashes.as_ref().err(),
            failures.system_since.as_ref().err(),
            failures.application_since.as_ref().err(),
            self.reliability_index.as_ref().err(),
            self.booted_at.as_ref().err(),
        ]
        .into_iter()
        .flatten()
        .collect()
    }
}

/// What went wrong on the device since a moment, as the Windows event logs keep it.
#[derive(Debug, Clone)]
pub struct Failures {
    pub blue_screens: Reading<Vec<DateTime<Utc>>>,
    pub unexpected_shutdowns: Reading<Vec<DateTime<Utc>>>,
    /// The time and, when the event names it, the program of each crash.
    pub app_crashes: Reading<Vec<(DateTime<Utc>, Option<String>)>>,
    /// From when the System log's counts are whole: its oldest event, or later when a count
    /// was capped; `None` when the log is empty.
    pub system_since: Reading<Option<DateTime<Utc>>>,
    pub application_since: Reading<Option<DateTime<Utc>>>,
}

/// A crash report this long after a power loss is the same blue screen: it is written once the dump
/// is copied out of the page file.
const DUMP_WRITTEN: TimeDelta = TimeDelta::hours(1);
/// Both may be written in one boot, the report first.
const SAME_BOOT: TimeDelta = TimeDelta::minutes(1);
/// The two come in either order within this.
const SAME_CRASH: TimeDelta = TimeDelta::minutes(10);

/// Blue screens and unexpected shutdowns, oldest first, from Kernel-Power 41 (the boot after any
/// unclean stop, with its BugcheckCode when read) and WER 1001 (a blue screen that left a dump),
/// both oldest first. A 1001 belongs to the coded 41 of its boot, else to the latest 41 before it. A 41 with a non-zero code is a blue
/// screen, and so is a 1001 that belongs to no such 41, so one crash counts once; a 41 with neither
/// is an unexpected shutdown.
pub fn split_crashes(
    power_losses: &[(DateTime<Utc>, Option<u32>)],
    bugcheck_reports: &[DateTime<Utc>],
) -> (Vec<DateTime<Utc>>, Vec<DateTime<Utc>>) {
    let coded = |(_, code): &(DateTime<Utc>, Option<u32>)| code.is_some_and(|code| code != 0);
    let loss_of = |report: &DateTime<Utc>| {
        let after = |within: TimeDelta, any: bool| {
            power_losses.iter().position(|loss| {
                let (at, _) = loss;
                at > report && *at - *report <= within && (any || coded(loss))
            })
        };
        let before = || {
            power_losses
                .iter()
                .rposition(|(at, _)| at <= report && *report - *at <= DUMP_WRITTEN)
        };
        after(SAME_BOOT, false)
            .or_else(before)
            .or_else(|| after(SAME_CRASH, true))
    };
    let mut blue_screens: Vec<DateTime<Utc>> = power_losses
        .iter()
        .filter(|loss| coded(loss))
        .map(|(at, _)| *at)
        .collect();
    let mut reported = HashSet::new();
    for report in bugcheck_reports {
        let loss = loss_of(report);
        if loss.is_none_or(|loss| !coded(&power_losses[loss])) {
            blue_screens.push(*report);
            reported.extend(loss);
        }
    }
    blue_screens.sort();
    let shutdowns = power_losses
        .iter()
        .enumerate()
        .filter(|(index, loss)| !coded(loss) && !reported.contains(index))
        .map(|(_, (at, _))| *at)
        .collect();
    (blue_screens, shutdowns)
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct HistoryEntry {
    pub date: Option<DateTime<Utc>>,
    pub operation: Option<HistoryOperation>,
    pub result: Option<HistoryResult>,
    pub hresult: i32,
    pub update_id: String,
    pub revision: i32,
    pub title: String,
    pub client_application_id: String,
}

/// The Defender platform, the Defender for Endpoint sensor, the Windows Security platform and the Malicious Software Removal Tool:
/// Windows Update brings them, but they change nothing about the OS. By KB: titles are translated.
pub fn is_maintenance_update(title: &str) -> bool {
    [
        DEFENDER_PLATFORM_KB,
        DEFENDER_ENDPOINT_KB,
        SECURITY_PLATFORM_KB,
        MALICIOUS_SOFTWARE_REMOVAL_KB,
    ]
    .iter()
    .any(|kb| title.contains(kb))
}

/// A successful install of an OS update: a KB that is neither maintenance nor another product's.
pub fn is_os_install(entry: &HistoryEntry) -> bool {
    entry.operation == Some(HistoryOperation::Install)
        && entry.result == Some(HistoryResult::Succeeded)
        && entry.title.contains("KB")
        && !is_maintenance_update(&entry.title)
        && !OTHER_PRODUCTS
            .iter()
            .any(|product| entry.title.contains(product))
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RebootSignals {
    pub wua_reboot_required: Reading<bool>,
    pub wu_reboot_required_key: Reading<bool>,
    pub cbs_reboot_pending: Reading<bool>,
    pub cbs_reboot_in_progress: Reading<bool>,
    pub pending_file_rename_entries: Reading<usize>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum RebootPending {
    Yes,
    No,
    Unknown,
}

impl RebootPending {
    pub fn from_signals(signals: &RebootSignals, applicable: &Reading<ApplicableSet>) -> Self {
        let os_signals = [
            &signals.wua_reboot_required,
            &signals.wu_reboot_required_key,
            &signals.cbs_reboot_pending,
            &signals.cbs_reboot_in_progress,
        ];
        let installed_update_waits = applicable
            .as_ref()
            .is_ok_and(|set| set.updates.iter().any(|update| update.reboot_required));
        if installed_update_waits || os_signals.iter().any(|signal| matches!(signal, Ok(true))) {
            Self::Yes
        } else if os_signals.iter().all(|signal| matches!(signal, Ok(false))) {
            Self::No
        } else {
            Self::Unknown
        }
    }
}

#[derive(Debug, Clone, Serialize)]
#[serde(untagged)]
pub enum RegValue {
    Number(u64),
    Text(String),
    Texts(Vec<String>),
    Bytes(Vec<u8>),
}

pub type RegValues = BTreeMap<String, RegValue>;

/// The value the agent writes next to its own Windows Update policy.
pub const AUTO_UPDATE_MARK: &str = "OpenFrameAutoUpdate";
/// What the agent writes in the AU policy key, after the mark, to take Windows' automatic updates
/// over: Windows keeps scanning and downloads, but installs nothing by itself except Defender
/// definitions. In this order a take-over cut short over automatic updates that were off still
/// reads as one.
pub const OUR_AU_VALUES: [(&str, u32); 2] = [("AUOptions", 3), ("NoAutoUpdate", 0)];
/// The mark's data when no policy was there before the agent.
pub const MARK_OVER_NOTHING: u32 = 1;
/// The mark's data when Windows Server's stock policy was there before the agent: giving back
/// leaves it.
pub const MARK_OVER_STOCK: u32 = 2;
/// The mark's data when someone had only turned Windows' automatic updates off before the agent:
/// giving back turns them off again.
pub const MARK_OVER_OFF: u32 = 3;
/// The mark's data when automatic updates were turned off beside Windows Server's stock policy, or
/// beside the same value on a client:
/// giving back restores both.
pub const MARK_OVER_STOCK_OFF: u32 = 4;
pub const MARKS: [u32; 4] = [
    MARK_OVER_NOTHING,
    MARK_OVER_STOCK,
    MARK_OVER_OFF,
    MARK_OVER_STOCK_OFF,
];
pub const AUTO_UPDATE_OFF: (&str, u32) = ("NoAutoUpdate", 1);
/// Windows Server ships the AU policy key with this value alone (sconfig "Download only"): the
/// same mode the agent sets.
pub const STOCK_SERVER_AU: (&str, u32) = ("AUOptions", 3);

/// Zero says no more than having no value.
const ZERO_MANAGES_NOTHING: [&str; 10] = [
    "NoAutoUpdate",
    "AUOptions",
    "NoAutoRebootWithLoggedOnUsers",
    "EnableFeaturedSoftware",
    "DisableOSUpgrade",
    "SetDisablePauseUXAccess",
    "SetDisableUXWUAccess",
    "DisableUXWUAccess",
    "SetUpdateNotificationLevel",
    "UpdateNotificationLevel",
];
/// What only holds back the restarts of Windows' own automatic updates, not the agent's, or hides
/// Windows Update and its notifications from the user.
const MANAGES_NOTHING: [(&str, u32); 6] = [
    ("NoAutoRebootWithLoggedOnUsers", 1),
    ("SetDisablePauseUXAccess", 1),
    ("SetDisableUXWUAccess", 1),
    ("SetUpdateNotificationLevel", 1),
    ("UpdateNotificationLevel", 1),
    ("UpdateNotificationLevel", 2),
];

/// An update policy value that leaves the updates to whoever installs them.
pub fn manages_nothing(name: &str, value: &RegValue) -> bool {
    MANAGES_NOTHING
        .iter()
        .any(|(found, data)| found.eq_ignore_ascii_case(name) && dword(value, *data))
        || dword(value, 0)
            && ZERO_MANAGES_NOTHING
                .iter()
                .any(|zero| zero.eq_ignore_ascii_case(name))
}

/// The AU policy key holds the agent's mark and its own values, and nothing else that manages.
pub fn ours_au(values: &RegValues) -> bool {
    let ours = |name: &str, value: &RegValue| {
        mark(name, value)
            || manages_nothing(name, value)
            || OUR_AU_VALUES
                .iter()
                .any(|(our_name, data)| our_name.eq_ignore_ascii_case(name) && dword(value, *data))
    };
    values.iter().any(|(name, value)| mark(name, value))
        && values.iter().all(|(name, value)| ours(name, value))
}

/// The AU policy key is the one Windows Server ships; beside it `NoAutoUpdate` is a policy's.
pub fn stock_server_au(values: &RegValues) -> bool {
    let (stock_name, stock_data) = STOCK_SERVER_AU;
    holds(values, stock_name, stock_data)
        && values.iter().all(|(name, value)| {
            name.eq_ignore_ascii_case(stock_name)
                || !name.eq_ignore_ascii_case(AUTO_UPDATE_OFF.0) && manages_nothing(name, value)
        })
}

/// Automatic updates are only turned off beside the policy Windows Server ships.
pub fn stock_server_au_off(values: &RegValues) -> bool {
    let stock = [STOCK_SERVER_AU, AUTO_UPDATE_OFF];
    stock.iter().all(|(name, data)| holds(values, name, *data))
        && values.iter().all(|(name, value)| {
            stock
                .iter()
                .any(|(found, _)| found.eq_ignore_ascii_case(name))
                || manages_nothing(name, value)
        })
}

/// The AU policy key only turns Windows' automatic updates off, as a tool that patched the device
/// before leaves it; `AUOptions` beside it says nothing while they are off.
pub fn auto_update_off(values: &RegValues) -> bool {
    let (off_name, off_data) = AUTO_UPDATE_OFF;
    holds(values, off_name, off_data)
        && values.iter().all(|(name, value)| {
            name.eq_ignore_ascii_case(off_name)
                || mark(name, value)
                || manages_nothing(name, value)
                || name.eq_ignore_ascii_case("AUOptions") && matches!(value, RegValue::Number(_))
        })
}

/// Automatic updates are off, or were when the agent took them over: in a domain its group policy
/// may be what turned them off. Asked after a take-over too, for the policy may come late.
pub fn domain_may_set(values: &RegValues) -> bool {
    auto_update_off(values)
        || [MARK_OVER_OFF, MARK_OVER_STOCK_OFF]
            .iter()
            .any(|data| holds(values, AUTO_UPDATE_MARK, *data))
}

fn mark(name: &str, value: &RegValue) -> bool {
    name.eq_ignore_ascii_case(AUTO_UPDATE_MARK) && MARKS.iter().any(|data| dword(value, *data))
}

fn holds(values: &RegValues, name: &str, data: u32) -> bool {
    values
        .iter()
        .any(|(found, value)| found.eq_ignore_ascii_case(name) && dword(value, data))
}

fn dword(value: &RegValue, data: u32) -> bool {
    matches!(value, RegValue::Number(number) if *number == u64::from(data))
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ManagementSignals {
    pub wu_policy: Reading<Option<RegValues>>,
    pub wu_au_policy: Reading<Option<RegValues>>,
    pub wu_ux_settings: Reading<Option<RegValues>>,
    pub update_policy_settings: Reading<Option<RegValues>>,
    pub mdm_update_policies: Reading<Option<RegValues>>,
    pub mdm_enrollments: Reading<Vec<MdmEnrollment>>,
    pub domain_joined: Reading<bool>,
    /// In a domain whose group policy sets Windows Update now.
    pub domain_sets_updates: Reading<bool>,
    pub entra_joined: Reading<bool>,
    pub config_mgr_client: Reading<bool>,
    pub service_start_types: Reading<BTreeMap<String, Option<u32>>>,
    pub update_services: Reading<Vec<UpdateService>>,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateService {
    pub service_id: String,
    pub name: String,
    pub is_managed: bool,
    pub is_registered_with_au: bool,
    pub is_default_au_service: bool,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DefenderFacts {
    pub signature_version: Option<String>,
    pub engine_version: Option<String>,
    /// The last time Defender got definitions; absent until its first update.
    pub signatures_updated_at: Option<DateTime<Utc>>,
    /// When the definitions in use were published: what Defender counts their age from.
    pub signatures_published_at: Option<DateTime<Utc>>,
    pub passive_mode: Option<u32>,
    pub service_start: Option<u32>,
    /// 1 when Defender's real-time protection is off: another antivirus took over, or someone
    /// switched it off.
    pub realtime_monitoring_disabled: Option<u32>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BitLockerFacts {
    pub mount_point: String,
    pub protection_status: u32,
    pub protector_types: Vec<u32>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WriteFilterFacts {
    pub current_enabled: bool,
    pub next_enabled: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(tag = "state", rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Manageability {
    Manageable,
    NotManageable { reasons: Vec<NotManageableReason> },
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum NotManageableReason {
    Unreadable,
    UnsupportedEdition,
    UnsupportedVersion,
    WriteFilter,
    Wsus,
    GroupPolicy,
    Mdm,
    ConfigMgr,
    UpdateServiceDisabled,
    #[serde(rename = "BITLOCKER_PRE_BOOT_INPUT")]
    BitLockerPreBootInput,
}

#[cfg(test)]
#[path = "model_tests.rs"]
mod tests;
