mod certificate;
mod checks;
pub mod healing;
mod network;
mod report;
pub mod runtimes;

use std::fmt;

use async_nats::rustls::ClientConfig;
use serde::Serialize;

use crate::installation_initial_config_service::{
    InstallConfigParams, InstallationInitialConfigService,
};
use crate::platform::DirectoryManager;
use crate::service::Service;
use crate::services::{InitialConfigurationService, LocalTlsConfigProvider, MachineIdService};

pub use report::DoctorReport;

/// What a finding is about, one per check. Scripts and support search for these names: don't rename them.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum Code {
    Arguments,
    Admin,
    Webview2,
    DotnetFramework,
    DirectoryWritable,
    DiskSpace,
    PowershellLanguageMode,
    MacosVersion,
    Config,
    Dns,
    Tcp,
    Tls,
    Nats,
    Clock,
    Proxy,
}

impl fmt::Display for Code {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        self.serialize(f)
    }
}

/// From best to worst, so the worst of several is their `max`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum Status {
    Pass,
    Info,
    Warn,
    Fail,
}

/// Automatic fix the healing submodule can run when a check flags it.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Remediation {
    InstallWebview2,
    InstallDotnet48,
}

#[derive(Debug, Serialize)]
pub struct Finding {
    pub code: Code,
    pub status: Status,
    pub title: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub advice: Option<String>,
    #[serde(skip)]
    pub remediation: Option<Remediation>,
}

impl Finding {
    pub fn pass(code: Code, title: impl Into<String>) -> Self {
        Self {
            code,
            status: Status::Pass,
            title: title.into(),
            advice: None,
            remediation: None,
        }
    }

    pub fn info(code: Code, title: impl Into<String>, advice: impl Into<String>) -> Self {
        Self::advised(Status::Info, code, title, advice)
    }

    pub fn warn(code: Code, title: impl Into<String>, advice: impl Into<String>) -> Self {
        Self::advised(Status::Warn, code, title, advice)
    }

    pub fn fail(code: Code, title: impl Into<String>, advice: impl Into<String>) -> Self {
        Self::advised(Status::Fail, code, title, advice)
    }

    fn advised(
        status: Status,
        code: Code,
        title: impl Into<String>,
        advice: impl Into<String>,
    ) -> Self {
        Self {
            status,
            advice: Some(advice.into()),
            ..Self::pass(code, title)
        }
    }

    pub fn with_remediation(mut self, remediation: Remediation) -> Self {
        self.remediation = Some(remediation);
        self
    }
}

/// The command that runs the checks.
#[derive(Clone, Copy)]
pub(crate) enum Mode<'a> {
    Install(&'a InstallConfigParams),
    /// A package manager's install, which has no tenant parameters: what needs them is checked by `auth`.
    PackageInstall,
    Auth(&'a InstallConfigParams),
    Doctor,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Step {
    Arguments,
    Admin,
    Runtimes,
    Webview2,
    Platform,
    BinDirectory,
    DiskSpace,
    DataDirectories,
    Config,
    Network,
}

impl<'a> Mode<'a> {
    fn command(self) -> &'static str {
        match self {
            Mode::Install(_) | Mode::PackageInstall => "install",
            Mode::Auth(_) => "auth",
            Mode::Doctor => "doctor",
        }
    }

    fn params(self) -> Option<&'a InstallConfigParams> {
        match self {
            Mode::Install(params) | Mode::Auth(params) => Some(params),
            Mode::PackageInstall | Mode::Doctor => None,
        }
    }

    fn steps(self) -> &'static [Step] {
        use Step::*;
        match self {
            Mode::Install(_) => &[
                Arguments,
                Admin,
                Runtimes,
                Platform,
                BinDirectory,
                DiskSpace,
                DataDirectories,
                Network,
            ],
            Mode::PackageInstall => &[Admin, BinDirectory, DiskSpace, DataDirectories],
            // The chat arrives right after registration, so its runtime is needed now; .NET is left to the agent.
            Mode::Auth(_) => &[Arguments, Admin, Webview2, Platform, DiskSpace, Network],
            Mode::Doctor => &[Admin, Runtimes, Platform, Config, Network],
        }
    }
}

pub(crate) async fn run(mode: Mode<'_>) -> DoctorReport {
    let findings = run_checks(mode, mode.steps(), &DirectoryManager::new()).await;
    DoctorReport::new(mode.command(), findings)
}

async fn run_checks(
    mode: Mode<'_>,
    steps: &[Step],
    directories: &DirectoryManager,
) -> Vec<Finding> {
    let mut host = mode
        .params()
        .and_then(InstallConfigParams::server_host)
        .map(str::to_string);

    run_steps(steps, async |step| match step {
        Step::Arguments => mode
            .params()
            .map(|params| checks::check_required_args(params, mode.command()))
            .into_iter()
            .collect(),
        Step::Admin => vec![checks::check_admin_privileges(mode.command())],
        Step::Runtimes => runtimes::checks(),
        Step::Webview2 => runtimes::check_webview2_runtime().into_iter().collect(),
        Step::Platform => checks::check_platform().await,
        Step::BinDirectory => {
            let install_path = Service::get_install_location();
            vec![checks::check_dir_writable(
                install_path.parent().unwrap_or(&install_path),
            )]
        }
        Step::DiskSpace => vec![checks::check_disk_space(directories.app_support_dir())],
        Step::DataDirectories => Vec::from(
            [
                directories.app_support_dir(),
                directories.secured_dir(),
                directories.logs_dir(),
                &checks::service_config_dir(),
            ]
            .map(checks::check_dir_writable),
        ),
        Step::Config => {
            let (finding, saved_host) = checks::check_config(
                &directories
                    .secured_dir()
                    .join(InitialConfigurationService::FILE_NAME),
                Service::is_installed(),
            );
            host = saved_host;
            vec![finding]
        }
        Step::Network => match &host {
            Some(host) => {
                let local_tls =
                    is_local_mode(mode, directories).then(|| local_tls_config(mode, directories));
                network::check_network(host, &local_machine_id(directories), local_tls).await
            }
            None => Vec::new(),
        },
    })
    .await
}

/// Runs the steps in order. Without the arguments or admin rights the rest would only fail for that reason.
async fn run_steps(
    steps: &[Step],
    mut run_step: impl AsyncFnMut(Step) -> Vec<Finding>,
) -> Vec<Finding> {
    let mut findings = Vec::new();
    for &step in steps {
        let found = run_step(step).await;
        let failed = found.iter().any(|finding| finding.status == Status::Fail);
        findings.extend(found);
        if failed && matches!(step, Step::Arguments | Step::Admin) {
            break;
        }
    }
    findings
}

/// Dev builds only: the agent then accepts the server's own certificate, and so do the checks.
fn is_local_mode(mode: Mode<'_>, directories: &DirectoryManager) -> bool {
    cfg!(feature = "local-mode")
        && match mode.params() {
            Some(params) => params.local_mode,
            None => InitialConfigurationService::new(directories.clone())
                .and_then(|config| config.is_local_mode())
                .unwrap_or(false),
        }
}

/// The TLS settings the agent has, or will have after the install, in local mode.
fn local_tls_config(
    mode: Mode<'_>,
    directories: &DirectoryManager,
) -> anyhow::Result<ClientConfig> {
    match mode.params() {
        Some(_) => LocalTlsConfigProvider::trusting(
            &InstallationInitialConfigService::local_ca_cert_path()?,
        ),
        None => {
            let config = InitialConfigurationService::new(directories.clone())?;
            LocalTlsConfigProvider::new(config).create_tls_config()
        }
    }
}

/// Same id the agent will send; created here if missing so the install reuses it. Best effort.
fn local_machine_id(directories: &DirectoryManager) -> String {
    MachineIdService::new(directories)
        .get_or_create()
        .ok()
        .filter(|id| reqwest::header::HeaderValue::from_str(id).is_ok())
        .unwrap_or_default()
}

#[cfg(test)]
#[path = "mod_tests.rs"]
mod tests;
