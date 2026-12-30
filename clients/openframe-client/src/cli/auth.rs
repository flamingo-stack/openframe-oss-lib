use std::process;

use anyhow::Result;
use tokio::runtime::Runtime;
use tracing::error;

use super::InstallArgs;
use crate::doctor::Mode;
use crate::installation_initial_config_service::{
    InstallConfigParams, InstallationInitialConfigService,
};
use crate::platform::DirectoryManager;
use crate::service::Service;
use crate::services::agent_registration_service::ensure_key_accepted;

pub(super) fn run(args: InstallArgs, rt: &Runtime) {
    crate::banner::print();
    let params = args.to_params();

    let mut report = super::preflight(Mode::Auth(&params), rt);
    super::init_file_logging();
    rt.block_on(Service::lock_data_folder(&DirectoryManager::new()));
    super::heal_if_needed(&mut report, rt);
    report.record();

    println!("\nSaving authentication...\n");
    if let Err(e) = rt.block_on(save_authentication(params, DirectoryManager::new())) {
        error!("Failed to save authentication: {:#}", e);
        println!("Authentication failed. Check logs for details.\n{:#}", e);
        process::exit(1);
    }
    restart_service(rt);
}

async fn save_authentication(
    params: InstallConfigParams,
    dir_manager: DirectoryManager,
) -> Result<()> {
    let config = InstallationInitialConfigService::build(params.clone())?;
    ensure_key_accepted(&config, &dir_manager).await?;
    InstallationInitialConfigService::new(dir_manager)?.build_and_save(params)
}

fn restart_service(rt: &Runtime) -> ! {
    // Restart so the new configuration is picked up now — and so a
    // re-auth on an already-running client takes effect at all.
    match rt.block_on(Service::nudge_restart()) {
        Ok(()) => {
            println!("Authentication saved. The device will register shortly.");
            process::exit(0);
        }
        Err(e) => {
            error!(
                "Failed to restart the service after saving authentication: {:#}",
                e
            );
            println!("\nAuthentication saved, but the OpenFrame service is stopped and could not be started.");
            println!("The device cannot register until it runs again. Start it with:");
            #[cfg(target_os = "windows")]
            println!("  sc start com.openframe.client");
            #[cfg(target_os = "macos")]
            println!("  sudo launchctl kickstart -k system/com.openframe.client");
            process::exit(1);
        }
    }
}

#[cfg(test)]
#[path = "auth_tests.rs"]
mod tests;
