use std::fmt;

use chrono::{DateTime, Utc};
use serde::Serialize;

use super::{Finding, Status};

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
            status: findings
                .iter()
                .map(|finding| finding.status)
                .max()
                .unwrap_or(Status::Pass),
            client_version: env!("OPENFRAME_VERSION"),
            created_at: Utc::now(),
            findings,
        }
    }

    pub(crate) fn findings(&self) -> &[Finding] {
        &self.findings
    }

    /// The agent cannot work. Every command takes its exit code from this.
    pub(crate) fn failed(&self) -> bool {
        self.status == Status::Fail
    }

    pub(crate) fn to_json(&self) -> String {
        serde_json::to_string_pretty(self).expect("a report holds only text, names and a date")
    }

    fn count(&self, status: Status) -> usize {
        self.findings
            .iter()
            .filter(|finding| finding.status == status)
            .count()
    }

    fn next_step(&self) -> String {
        match (self.command, self.status) {
            ("auth", Status::Fail) => {
                "Nothing was saved. Fix the failed checks above, then run 'openframe-client auth' again.".to_string()
            }
            (command, Status::Fail) => {
                format!("Fix the failed checks above, then run 'openframe-client {command}' again.")
            }
            ("doctor", Status::Warn) => {
                "The agent can work, but the warnings above may limit it. Follow their advice.".to_string()
            }
            ("doctor", _) => self
                .findings
                .iter()
                .find(|finding| finding.status == Status::Info)
                .and_then(|finding| finding.advice.clone())
                .unwrap_or_else(|| "None, all checks passed.".to_string()),
            (command, Status::Warn) => format!(
                "None, {command} continues, but the warnings above may limit the agent. Follow their advice afterwards."
            ),
            (command, _) => format!("None, {command} continues."),
        }
    }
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
