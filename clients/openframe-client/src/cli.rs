mod agent;
mod auth;
mod healthcheck;
mod install;
mod permissions;
mod restart;
mod uninstall;

use crate::doctor::healing::{HealOutcome, HealResult};
use crate::doctor::{DoctorReport, Mode, Remediation};
use crate::installation_initial_config_service::InstallConfigParams;
use crate::models::RemoteAccessMode;
use anyhow::Result;
use clap::{Args, Parser, Subcommand};
use std::process;

use tokio::runtime::Runtime;

pub const RESTART_SERVICE_SUBCOMMAND: &str = "restart-service";

#[derive(Parser)]
#[command(name = "openframe-client", author, version = env!("OPENFRAME_VERSION"), about, long_about = None)]
struct Cli {
    #[command(subcommand)]
    command: Option<Commands>,
}

#[derive(Args, Debug, Clone)]
struct InstallArgs {
    #[arg(long = "serverUrl")]
    server_url: Option<String>,

    #[arg(long = "initialKey")]
    initial_key: Option<String>,

    /// Key for the logs stream; fetched after registration when absent
    #[arg(long = "logKey")]
    log_key: Option<String>,

    #[cfg(feature = "local-mode")]
    #[arg(long = "localMode", default_value_t = false)]
    local_mode: bool,

    #[arg(long = "orgId")]
    org_id: Option<String>,

    #[arg(long = "userId")]
    user_id: Option<String>,

    #[arg(long = "tag")]
    tags: Vec<String>,

    /// Remote access mode to set on this device once it registers (default: the customer's)
    #[arg(long = "remote-access-mode", value_enum)]
    remote_access_mode: Option<RemoteAccessMode>,
}

impl InstallArgs {
    fn to_params(&self) -> InstallConfigParams {
        InstallConfigParams {
            server_url: self.server_url.clone(),
            initial_key: self.initial_key.clone(),
            log_key: self.log_key.clone(),
            org_id: self.org_id.clone(),
            user_id: self.user_id.clone(),
            #[cfg(feature = "local-mode")]
            local_mode: self.local_mode,
            #[cfg(not(feature = "local-mode"))]
            local_mode: false,
            tags: self.tags.clone(),
            remote_access_mode: self.remote_access_mode,
        }
    }
}

#[derive(Subcommand)]
enum Commands {
    /// Install the OpenFrame client as a system service
    Install(InstallArgs),
    /// Authenticate an installed client with its tenant (second step after a parameterless install)
    Auth(InstallArgs),
    /// Uninstall the OpenFrame client service
    Uninstall,
    /// Run as a service (used by service manager)
    #[command(hide = true)]
    RunAsService,
    /// Check if the current process has the required permissions
    #[command(hide = true)]
    CheckPermissions,
    /// Run environment health check (reads config from installed agent)
    Doctor {
        /// Print the report as JSON
        #[arg(long)]
        json: bool,
    },
    /// Stop and start the client service (run detached by the client to apply feature flags)
    #[command(hide = true, name = RESTART_SERVICE_SUBCOMMAND)]
    RestartService,
}

/// Parse CLI arguments and run the requested OpenFrame client command.
pub fn run() -> Result<()> {
    crate::platform::configure_console();

    let cli = Cli::parse();
    let rt = Runtime::new()?;

    match cli.command {
        Some(Commands::Install(args)) => install::run(args, &rt),
        Some(Commands::Auth(args)) => auth::run(args, &rt),
        Some(Commands::Doctor { json }) => healthcheck::run(json, &rt),
        Some(Commands::Uninstall) => uninstall::run(&rt),
        Some(Commands::RunAsService) => agent::run_as_service(),
        Some(Commands::CheckPermissions) => permissions::run(),
        Some(Commands::RestartService) => restart::run(&rt),
        None => agent::run_legacy(&rt),
    }

    Ok(())
}

fn init_logging() {
    if let Err(e) = crate::logging::init(None, None) {
        eprintln!("Failed to initialize logging: {}", e);
        process::exit(1);
    }
}

fn init_file_logging() {
    if let Err(e) = crate::logging::init_file_only(None, None) {
        eprintln!("Failed to initialize logging: {}", e);
        process::exit(1);
    }
}

/// Prints what the checks found; a failed one ends the command.
fn preflight(mode: Mode<'_>, rt: &Runtime) -> DoctorReport {
    let report = rt.block_on(crate::doctor::run(mode));
    println!("{report}");

    if report.failed() {
        report.record();
        process::exit(report.exit_code());
    }
    report
}

fn heal_if_needed(report: &mut DoctorReport, rt: &Runtime) {
    // A link the lock could not remove would send the runtime installers to a folder a user controls.
    if crate::doctor::healing::pending(report.findings()).is_empty()
        || crate::platform::DirectoryManager::new()
            .perform_health_check()
            .is_err()
    {
        return;
    }

    println!(
        "
Attempting automatic fixes (this may take a few minutes)..."
    );
    let heals = rt.block_on(crate::doctor::runtimes::heal(report.findings()));
    print_heal_outcomes(&heals);
    report.update(crate::doctor::runtimes::checks());
}

fn print_heal_outcomes(heals: &[HealResult]) {
    for heal in heals {
        let label = match heal.remediation {
            Remediation::InstallWebview2 => "WebView2 Runtime install",
            Remediation::InstallDotnet48 => ".NET Framework 4.8 install",
        };
        match &heal.outcome {
            HealOutcome::Healed => println!("  [+] {} fixed", label),
            HealOutcome::RestartRequired => {
                println!("  [+] {} done; restart Windows to finish it", label)
            }
            HealOutcome::StillRunning => println!(
                "  [!] {} still running in the background; run 'openframe-client doctor' later to check",
                label
            ),
            HealOutcome::Unsupported => println!(
                "  [x] {} not possible: this Windows version does not meet its requirements",
                label
            ),
            HealOutcome::Failed(e) => println!("  [x] {} failed: {}", label, e),
        }
    }
}

#[cfg(test)]
#[path = "cli_tests.rs"]
mod tests;
