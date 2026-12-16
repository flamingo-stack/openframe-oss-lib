pub mod windows;

use std::sync::OnceLock;

#[cfg(target_os = "windows")]
use tracing::warn;
use windows::{Manageability, Source, StabilitySignals, WindowsInventory};

/// `Source::Online` asks Microsoft for updates first, where the device is manageable. Blocking.
#[cfg(target_os = "windows")]
pub fn read_from(source: Source) -> Option<(WindowsInventory, Manageability)> {
    let known = read()?;
    if source == Source::Cache || known.1 != Manageability::Manageable {
        return Some(known);
    }
    if let Err(error) = windows::search_online() {
        warn!(?error, "Windows did not finish looking for updates");
    }
    // Windows may still be busy with the search: what it said before it holds.
    read().map(|found| if found.1.unread() { known } else { found })
}

#[cfg(not(target_os = "windows"))]
pub fn read_from(_source: Source) -> Option<(WindowsInventory, Manageability)> {
    None
}

static OUR_SERVER: OnceLock<String> = OnceLock::new();

/// The host of the agent's own server. Until it is set a device our Fleet enrolled counts as
/// managed by someone else.
pub fn set_our_server(host: String) {
    let _ = OUR_SERVER.set(host);
}

#[cfg(target_os = "windows")]
fn our_server() -> Option<String> {
    OUR_SERVER.get().cloned()
}

#[cfg(target_os = "windows")]
pub fn read() -> Option<(WindowsInventory, Manageability)> {
    let inventory = windows::read_inventory();
    let manageability = windows::manageability(&inventory);
    Some((inventory, manageability))
}

#[cfg(not(target_os = "windows"))]
pub fn read() -> Option<(WindowsInventory, Manageability)> {
    None
}

/// What the backend rates the stability of updates from. Blocking. `None` off Windows.
#[cfg(target_os = "windows")]
pub fn read_stability() -> Option<StabilitySignals> {
    Some(windows::read_stability())
}

#[cfg(not(target_os = "windows"))]
pub fn read_stability() -> Option<StabilitySignals> {
    None
}

/// Windows stops installing updates by itself; it keeps scanning and downloading, and Defender
/// keeps its definitions. The caller checks
/// first that the device is manageable.
#[cfg(target_os = "windows")]
pub fn take_over_auto_update() -> std::io::Result<()> {
    windows::take_over()
}

/// Windows stops installing updates by itself, then a pause the user set in Settings ends;
/// `Ok(false)` when there was none. The caller checks first that the device is manageable.
#[cfg(target_os = "windows")]
pub fn take_over_and_resume() -> std::io::Result<bool> {
    windows::take_over_and_resume()
}

/// Gives Windows its own automatic updates back; `Ok(false)` when the agent had not taken them.
#[cfg(target_os = "windows")]
pub fn give_back_auto_update() -> std::io::Result<bool> {
    windows::give_back()
}

#[cfg(target_os = "windows")]
pub fn auto_update_taken_over() -> std::io::Result<bool> {
    windows::taken_over()
}

/// Asks Defender to download and install its latest definitions now; bounded.
#[cfg(target_os = "windows")]
pub async fn refresh_defender_definitions() -> anyhow::Result<()> {
    windows::refresh_definitions().await
}

#[cfg(not(target_os = "windows"))]
pub async fn refresh_defender_definitions() -> anyhow::Result<()> {
    anyhow::bail!("Defender exists on Windows only")
}

#[cfg(not(target_os = "windows"))]
pub fn take_over_auto_update() -> std::io::Result<()> {
    Err(std::io::Error::new(
        std::io::ErrorKind::Unsupported,
        "Windows Update exists on Windows only",
    ))
}

#[cfg(not(target_os = "windows"))]
pub fn take_over_and_resume() -> std::io::Result<bool> {
    Ok(false)
}

#[cfg(not(target_os = "windows"))]
pub fn give_back_auto_update() -> std::io::Result<bool> {
    Ok(false)
}

#[cfg(not(target_os = "windows"))]
pub fn auto_update_taken_over() -> std::io::Result<bool> {
    Ok(false)
}
