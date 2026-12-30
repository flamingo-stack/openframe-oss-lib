pub mod app_bundle;
pub mod app_close;
pub(crate) mod binary_swap;
pub mod binary_version;
pub mod binary_writer;
pub mod console;
pub mod detached_process;
pub mod directories;
pub mod dmg_extractor;
pub mod dotnet_framework;
pub mod file_acl;
pub mod file_lock;
pub mod installation_detector;
pub mod lock_recovery;
pub mod machine_info_persistence;
pub mod mdm_enrollment;
#[cfg(target_os = "windows")]
pub mod mdm_unenroll;
pub mod orphan_reaper;
pub mod os_updates;
pub mod os_version;
pub mod permissions;
pub mod process_command;
pub mod process_kill;
pub mod process_snapshot;
pub mod process_tree;
pub mod secured_lock;
pub mod system_service;
pub(crate) mod tactical_settings;
pub mod tool_updater;
pub mod uninstall;
pub mod update_scripts;
pub mod updater_launcher;
pub mod user_session;

#[cfg(target_os = "windows")]
pub mod apps_entry;
#[cfg(target_os = "macos")]
pub mod archive_permissions;
#[cfg(any(target_os = "macos", windows))]
pub(crate) mod chat_channel;
#[cfg(target_os = "windows")]
pub mod keep_awake;
#[cfg(target_os = "windows")]
pub mod powershell;
#[cfg(target_os = "macos")]
pub mod preferences_writer;
#[cfg(target_os = "windows")]
pub mod privilege;
#[cfg(target_os = "windows")]
pub(crate) mod process_image;
#[cfg(any(target_os = "macos", windows))]
pub(crate) mod reinstall;
#[cfg(target_os = "windows")]
pub(crate) mod webview2;
#[cfg(target_os = "windows")]
pub mod windows_cleanup;
#[cfg(target_os = "windows")]
pub mod windows_path_migration;
#[cfg(target_os = "windows")]
pub mod windows_restart;

// Re-export commonly used items
pub use binary_writer::{set_executable_permissions, write_executable};
pub use console::configure_console;
#[cfg(target_os = "macos")]
pub use directories::{remove_app_bundle, remove_app_bundle_path, remove_chat_notifiers};
pub use directories::{DirectoryError, DirectoryManager};
pub use dmg_extractor::DmgExtractor;
#[cfg(target_os = "windows")]
pub use file_lock::{
    format_locking_processes, get_locking_processes, is_file_in_use_error, log_file_lock_info,
    LockingProcess,
};
pub use installation_detector::detect_actual_installation;
pub use permissions::{Capability, PermissionError, PermissionUtils, Permissions};
#[cfg(target_os = "windows")]
pub use powershell::get_powershell_path;
#[cfg(target_os = "windows")]
pub(crate) use powershell::run_script_from_stdin;
pub(crate) use tool_updater::old_binary_running;
pub use tool_updater::{
    create_migrator, create_updater, needs_migration, run_migration, run_update, ToolUpdater,
    ToolUpdaterDeps, UpdateContext,
};
pub use uninstall::{orbit_dir, remove_directory_with_retry};
