use std::sync::Arc;
use std::time::Duration;

use anyhow::{bail, Context};
use openframe::platform::os_updates::{
    self,
    windows::{Machine, Manageability, System, UpdateId},
};
use openframe::services::agent_work::{AgentWork, RestartSignals, WindowsRestart};
use openframe::services::execution_service::ExecutionService;
use openframe::services::os_updates::defender::definitions_stale;
use openframe::services::os_updates::stability::{stability, HISTORY_LOOKBACK, TRACKED};
use openframe::services::os_updates::update::{OsUpdateActivity, OsUpdater};
use openframe::services::tool_ops::ToolOps;
use openframe::services::tool_run_manager::ClientUpdatePendingFlag;
use openframe::utils::in_progress::InProgress;
use openframe::utils::latch::Latch;

const USAGE: &str = "\
VM ONLY: installs Windows updates and restarts Windows. Never run it on a developer's machine.
Run it elevated or as SYSTEM.

  probe_os_update_install gate          read-only: the gate the install checks first
  probe_os_update_install stability     read-only: what went wrong after each update (30 days)
  probe_os_update_install auto-update state|take-over|give-back
                                        take-over runs only when the gate says manageable
  probe_os_update_install defender [refresh]
                                        Defender's definitions, whether the agent calls them
                                        stale, and with refresh asks Defender to update them
  probe_os_update_install states <updateId:revision>...
  probe_os_update_install install [--accept-eula] <updateId:revision>...
  probe_os_update_install restart [--unattended] <grace-seconds>
                                        --unattended restarts only while nobody is signed in
  probe_os_update_install presence      read-only: nobody, away (locked or disconnected), active

Ids are the `identifier` values of probe_os_updates.";

#[tokio::main]
async fn main() -> anyhow::Result<()> {
    tracing_subscriber::fmt()
        .with_writer(std::io::stderr)
        .init();
    let args: Vec<String> = std::env::args().skip(1).collect();
    let Some((command, rest)) = args.split_first() else {
        bail!(USAGE);
    };
    let client_update = ClientUpdatePendingFlag::default();
    let updater = OsUpdater::new(
        Arc::new(System),
        OsUpdateActivity::default(),
        RestartSignals {
            client_update: client_update.view(),
            agent_restart: Latch::default().view(),
            windows_restart: WindowsRestart::default(),
            uninstall: Latch::default().view(),
        },
        AgentWork {
            busy_tools: ToolOps::default().busy_tools(),
            running_scripts: ExecutionService::new(&openframe::models::FeatureFlags::default())
                .running_scripts(),
            client_update: client_update.view(),
            package_upgrades: InProgress::default().view(),
        },
    );
    match command.as_str() {
        "gate" => {
            let mut session = System
                .open_session()
                .map_err(|error| anyhow::anyhow!("{error:?}"))?;
            println!("{:#?}", session.gate());
        }
        "stability" => {
            let now = chrono::Utc::now();
            let (history, failures) =
                os_updates::read_stability_inputs(now - HISTORY_LOOKBACK, now - TRACKED)
                    .context("Windows only")?;
            let history = history.map_err(|error| anyhow::anyhow!("{error:?}"))?;
            let counts = stability(&history, &failures, now);
            println!("{}", serde_json::to_string_pretty(&counts)?);
        }
        "auto-update" => {
            let action = rest.first().map(String::as_str).context(USAGE)?;
            let manageability = || -> anyhow::Result<Manageability> {
                let mut session = System
                    .open_session()
                    .map_err(|error| anyhow::anyhow!("{error:?}"))?;
                Ok(session.gate().manageability)
            };
            match action {
                "state" => {}
                "take-over" => {
                    let before = manageability()?;
                    if before != Manageability::Manageable {
                        bail!("not taken over, the device is not manageable: {before:?}");
                    }
                    os_updates::take_over_auto_update()?;
                    println!("taken over");
                }
                "give-back" => println!("given back: {}", os_updates::give_back_auto_update()?),
                _ => bail!(USAGE),
            }
            println!("taken over now: {}", os_updates::auto_update_taken_over()?);
            println!("gate: {:?}", manageability()?);
        }
        "defender" => {
            let defender = || -> anyhow::Result<()> {
                let (inventory, _) = os_updates::read().context("Windows only")?;
                println!("{:#?}", inventory.defender);
                println!("stale: {}", definitions_stale(&inventory));
                Ok(())
            };
            defender()?;
            if rest.first().map(String::as_str) == Some("refresh") {
                let started = std::time::Instant::now();
                let refreshed = os_updates::refresh_defender_definitions().await;
                println!("refresh: {refreshed:?} after {:?}", started.elapsed());
                defender()?;
            }
        }
        "states" => println!("{:#?}", updater.states(ids(rest)?).await),
        "install" => {
            let accept_eula = rest.iter().any(|arg| arg == "--accept-eula");
            let ids = ids(&rest
                .iter()
                .filter(|arg| *arg != "--accept-eula")
                .cloned()
                .collect::<Vec<_>>())?;
            println!("{:#?}", updater.install(ids, accept_eula, None).await);
        }
        "restart" => {
            let unattended = rest.first().map(String::as_str) == Some("--unattended");
            let grace: u64 = rest
                .get(usize::from(unattended))
                .context(USAGE)?
                .parse()
                .context("grace-seconds is a whole number")?;
            let grace = Duration::from_secs(grace);
            let answer = if unattended {
                updater.restart_unattended(grace).await
            } else {
                updater.restart(grace).await
            };
            println!("{answer:#?}");
        }
        "presence" => println!("{:?}", System.presence()),
        _ => bail!(USAGE),
    }
    Ok(())
}

fn ids(args: &[String]) -> anyhow::Result<Vec<UpdateId>> {
    if args.is_empty() {
        bail!(USAGE);
    }
    args.iter()
        .map(|arg| arg.parse().map_err(anyhow::Error::from))
        .collect()
}
