pub mod windows;

use std::sync::OnceLock;

use windows::{Manageability, WindowsInventory};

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
