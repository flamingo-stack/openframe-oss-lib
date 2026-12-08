use std::ffi::CString;
use std::path::PathBuf;

use anyhow::{anyhow, Result};
use nix::unistd::User;
use tokio::process::Command;

use crate::executor::{NoInteractiveUser, Privilege};

pub(crate) enum RunAs {
    Current,
    User(UserInfo),
}

pub(crate) struct UserInfo {
    pub username: String,
    pub uid: u32,
    pub gid: u32,
    pub home_dir: PathBuf,
}

pub(crate) async fn console_user_present() -> bool {
    console_user().await.is_some()
}

pub(crate) async fn resolve_run_as(privilege: Privilege) -> Result<RunAs> {
    match privilege {
        Privilege::Agent => Ok(RunAs::Current),
        Privilege::User => run_as_console_user(console_user().await),
    }
}

fn run_as_console_user(console_user: Option<String>) -> Result<RunAs> {
    let username = console_user.ok_or(NoInteractiveUser(
        "no active interactive user (USER privilege)",
    ))?;
    Ok(RunAs::User(lookup_user(&username)?))
}

fn lookup_user(username: &str) -> Result<UserInfo> {
    let user = User::from_name(username)
        .map_err(|e| anyhow!("failed to look up user '{username}': {e}"))?
        .ok_or_else(|| anyhow!("user '{username}' not found"))?;
    Ok(UserInfo {
        username: username.to_string(),
        uid: user.uid.as_raw(),
        gid: user.gid.as_raw(),
        home_dir: user.dir,
    })
}

#[cfg(target_os = "macos")]
async fn console_user() -> Option<String> {
    let output = Command::new("stat")
        .args(["-f", "%Su", "/dev/console"])
        .output()
        .await
        .ok()?;
    let user = String::from_utf8_lossy(&output.stdout).trim().to_string();
    crate::platform::user_session::is_login_user(&user).then_some(user)
}

#[cfg(not(target_os = "macos"))]
async fn console_user() -> Option<String> {
    if let Ok(output) = Command::new("loginctl")
        .args(["list-sessions", "--no-legend"])
        .output()
        .await
    {
        let text = String::from_utf8_lossy(&output.stdout);
        for line in text.lines() {
            let fields: Vec<&str> = line.split_whitespace().collect();
            if fields.len() >= 4 && fields[3].starts_with("seat") {
                let user = fields[2];
                if !user.is_empty() && user != "root" {
                    return Some(user.to_string());
                }
            }
        }
    }

    let output = Command::new("who").output().await.ok()?;
    String::from_utf8_lossy(&output.stdout)
        .lines()
        .filter_map(|line| line.split_whitespace().next())
        .find(|user| !user.is_empty() && *user != "root")
        .map(|user| user.to_string())
}

pub(crate) fn configure_preexec(cmd: &mut Command, run_as: &RunAs) -> Result<()> {
    let switch = match run_as {
        RunAs::Current => None,
        RunAs::User(user) => {
            let current = unsafe { libc::geteuid() };
            if user.uid == current {
                None
            } else if current != 0 {
                return Err(anyhow!(
                    "run_as_user '{}' requires the agent to run as root",
                    user.username
                ));
            } else {
                cmd.env("HOME", &user.home_dir);
                cmd.env("USER", &user.username);
                cmd.env("LOGNAME", &user.username);
                if user.home_dir.is_dir() {
                    cmd.current_dir(&user.home_dir);
                }
                Some((user.uid, user.gid, CString::new(user.username.as_bytes())?))
            }
        }
    };

    unsafe {
        cmd.pre_exec(move || {
            if libc::setpgid(0, 0) == -1 {
                return Err(std::io::Error::last_os_error());
            }
            if let Some((uid, gid, ref username)) = switch {
                if libc::initgroups(username.as_ptr(), gid as _) == -1 {
                    return Err(std::io::Error::last_os_error());
                }
                if libc::setgid(gid) == -1 {
                    return Err(std::io::Error::last_os_error());
                }
                if libc::setuid(uid) == -1 {
                    return Err(std::io::Error::last_os_error());
                }
            }
            Ok(())
        });
    }
    Ok(())
}

#[cfg(test)]
#[path = "run_as_user_tests.rs"]
mod tests;
