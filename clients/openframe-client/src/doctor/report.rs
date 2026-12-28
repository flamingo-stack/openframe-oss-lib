use std::fmt;

use anyhow::{Context, Result};
use chrono::{DateTime, Utc};
use serde::Serialize;
use tracing::{error, info, warn};

use super::{Code, Finding, Status};
use crate::platform::permissions::PermissionUtils;
use crate::platform::DirectoryManager;
use crate::utils::fs::atomic_write;

const REPORT_FILE: &str = "doctor_report.json";

/// A finished run: what each check found and what the admin does next.
#[derive(Debug, Serialize)]
pub struct DoctorReport {
    command: &'static str,
    status: Status,
    client_version: &'static str,
    created_at: DateTime<Utc>,
    findings: Vec<Finding>,
}

impl DoctorReport {
    pub(super) fn new(command: &'static str, findings: Vec<Finding>) -> Self {
        Self {
            command,
            status: worst(&findings),
            client_version: env!("OPENFRAME_VERSION"),
            created_at: Utc::now(),
            findings,
        }
    }

    pub(crate) fn findings(&self) -> &[Finding] {
        &self.findings
    }

    /// Puts what a check found after an automatic fix in place of what it found before.
    pub(crate) fn update(&mut self, fresh: Vec<Finding>) {
        for finding in fresh {
            if let Some(old) = self
                .findings
                .iter_mut()
                .find(|old| old.code == finding.code)
            {
                *old = finding;
            }
        }
        self.status = worst(&self.findings);
    }

    /// The agent cannot work.
    pub(crate) fn failed(&self) -> bool {
        self.status == Status::Fail
    }

    pub(crate) fn exit_code(&self) -> i32 {
        i32::from(self.failed())
    }

    pub(crate) fn to_json(&self) -> String {
        serde_json::to_string_pretty(self).expect("a report holds only text, names and a date")
    }

    /// Saves the report on the device and writes what it found to the agent log. Best effort.
    pub(crate) fn record(&self) {
        if let Err(e) = self.record_in(&DirectoryManager::new(), PermissionUtils::is_admin()) {
            eprintln!("Could not record the doctor report: {e:#}");
        }
    }

    fn record_in(&self, directories: &DirectoryManager, is_admin: bool) -> Result<()> {
        // Without admin rights this would create the client's folders with the wrong owner.
        if !is_admin {
            return Ok(());
        }
        // `doctor` writes here without logging setup, which locks these folders first.
        #[cfg(windows)]
        let locked = crate::platform::secured_lock::apply_top(directories);
        directories.ensure_directories()?;
        let saved = atomic_write(&directories.secured_dir().join(REPORT_FILE), self.to_json());
        crate::logging::write_now(directories, || {
            #[cfg(windows)]
            crate::platform::secured_lock::log(&locked);
            self.log_findings();
        })
        .context("cannot write to the agent log")?;
        saved.context("cannot save the report")
    }

    fn log_findings(&self) {
        for finding in &self.findings {
            let (command, code) = (self.command, finding.code);
            let (title, advice) = (&finding.title, finding.advice.as_deref());
            match finding.status {
                Status::Pass => {}
                Status::Info => info!(command, %code, advice, "Doctor: {title}"),
                Status::Warn => warn!(command, %code, advice, "Doctor: {title}"),
                Status::Fail => error!(command, %code, advice, "Doctor: {title}"),
            }
        }
    }

    fn count(&self, status: Status) -> usize {
        self.findings
            .iter()
            .filter(|finding| finding.status == status)
            .count()
    }

    /// What a device needs first: the client, or its configuration.
    fn setup_step(&self) -> Option<&str> {
        self.findings
            .iter()
            .find(|finding| finding.code == Code::Config && finding.status == Status::Info)
            .and_then(|finding| finding.advice.as_deref())
    }

    fn next_step(&self) -> String {
        match (self.command, self.status) {
            ("auth", Status::Fail) => {
                "Nothing was saved. Fix the failed checks above, then run 'openframe-client auth' again.".to_string()
            }
            (command, Status::Fail) => {
                format!("Fix the failed checks above, then run 'openframe-client {command}' again.")
            }
            ("doctor", status) => match self.setup_step() {
                Some(advice) => advice.to_string(),
                None if status == Status::Warn => {
                    "Follow the advice above. No check failed, but the warnings can limit the agent or keep it from connecting.".to_string()
                }
                None => "None, all checks passed.".to_string(),
            },
            (command, Status::Warn) => format!(
                "Follow the advice above: the warnings can limit the agent or keep it from connecting. The {command} continues."
            ),
            (command, _) => format!("None, {command} continues."),
        }
    }
}

fn worst(findings: &[Finding]) -> Status {
    findings
        .iter()
        .map(|finding| finding.status)
        .max()
        .unwrap_or(Status::Pass)
}

impl fmt::Display for DoctorReport {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        writeln!(
            f,
            "\nOpenFrame Doctor \u{2014} openframe-client {}\n",
            self.command
        )?;
        for finding in &self.findings {
            // The one-click installer shows the "[x]" lines, each with the line after it: keep both on one line.
            match finding.status {
                Status::Pass => writeln!(f, "  [+] {}", finding.title)?,
                Status::Info => writeln!(f, "  [i] {} ({})", finding.title, finding.code)?,
                Status::Warn => writeln!(f, "  [!] {} ({})", finding.title, finding.code)?,
                Status::Fail => writeln!(f, "  [x] {} ({})", finding.title, finding.code)?,
            }
            if let Some(advice) = &finding.advice {
                writeln!(f, "      {advice}")?;
            }
        }
        writeln!(
            f,
            "\nSummary: {} pass, {} info, {} warn, {} fail",
            self.count(Status::Pass),
            self.count(Status::Info),
            self.count(Status::Warn),
            self.count(Status::Fail)
        )?;
        write!(f, "Next step: {}", self.next_step())
    }
}

#[cfg(test)]
#[path = "report_tests.rs"]
mod tests;
