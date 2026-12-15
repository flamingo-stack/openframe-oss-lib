use serde::Serialize;

pub const HOSTNAME_KIND: &str = "hostname";

#[derive(Debug, Serialize)]
pub struct HostnameReportMessage {
    pub hostname: String,
}
