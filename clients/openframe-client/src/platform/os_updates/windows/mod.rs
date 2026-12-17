#[cfg(test)]
pub(crate) mod fixtures;
#[cfg(any(target_os = "windows", test))]
mod gate;
#[cfg(any(target_os = "windows", test))]
mod history_walk;
mod model;
mod session;

#[cfg(target_os = "windows")]
mod auto_update;
#[cfg(target_os = "windows")]
mod cim;
#[cfg(target_os = "windows")]
mod defender;
#[cfg(target_os = "windows")]
mod event_log;
#[cfg(target_os = "windows")]
mod machine;
#[cfg(target_os = "windows")]
mod pause;
#[cfg(target_os = "windows")]
mod read;
#[cfg(target_os = "windows")]
mod wua;
#[cfg(target_os = "windows")]
mod wua_session;

#[cfg(target_os = "windows")]
pub(super) use auto_update::{give_back, take_over, taken_over};
#[cfg(target_os = "windows")]
pub(super) use defender::refresh_definitions;
#[cfg(target_os = "windows")]
pub(crate) use gate::enrolled_only_in_our_mdm;
#[cfg(any(target_os = "windows", test))]
pub(crate) use gate::manageability;
#[cfg(target_os = "windows")]
pub(crate) use machine::mdm_enrollments;
pub use model::*;
#[cfg(target_os = "windows")]
pub(super) use pause::take_over_and_resume;
#[cfg(target_os = "windows")]
pub(super) use read::{read_inventory, read_stability};
pub use session::*;
#[cfg(target_os = "windows")]
pub(super) use wua::search_online;
