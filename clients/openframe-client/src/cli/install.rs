use std::process;

use tokio::runtime::Runtime;
use tracing::error;

use super::InstallArgs;
use crate::doctor::{DoctorReport, Mode};
use crate::installation_initial_config_service::InstallConfigParams;
use crate::service::Service;

pub(super) fn run(args: InstallArgs, rt: &Runtime) {
    crate::banner::print();
    let params = args.to_params();
    let parameterless = params.is_parameterless();

    let report = preflight(&params, parameterless, rt);
    super::init_file_logging();

    if !Service::is_installed() {
        super::heal_if_needed(report.findings(), rt);
    }

    install(params, parameterless, &report, rt);
}

fn preflight(params: &InstallConfigParams, parameterless: bool, rt: &Runtime) -> DoctorReport {
    let mode = if parameterless {
        Mode::PackageInstall
    } else {
        Mode::Install(params)
    };
    let report = rt.block_on(crate::doctor::run(mode));
    println!("{report}");

    if report.failed() {
        report.record();
        process::exit(1);
    }
    report
}

fn install(
    params: InstallConfigParams,
    parameterless: bool,
    report: &DoctorReport,
    rt: &Runtime,
) -> ! {
    println!("\nStarting installation...\n");

    let installed = rt.block_on(Service::install(params));
    // Not earlier: on a reinstall the old client's uninstall deletes the log and the saved report.
    report.record();
    match installed {
        Ok(_) => {
            println!("OpenFrame agent installed successfully.");
            if parameterless {
                print_next_steps();
            }
            process::exit(0);
        }
        Err(e) => {
            error!("Install failed: {:#}", e);
            // On a reinstall the uninstall has deleted the log file, so this output is the only trace.
            // The one-click installer finds the reason by "Installation failed" at the start of the line: don't reword it.
            println!("Installation failed. Check logs for details.\n{:#}", e);
            process::exit(1);
        }
    }
}

fn print_next_steps() {
    println!("\nNot authenticated yet. Get your auth command from your OpenFrame dashboard → Devices → Add device.");
    #[cfg(target_os = "windows")]
    println!("Open a new terminal first so the 'openframe-client' command is on PATH.");
    println!("Updates are managed by the OpenFrame platform.");
}
