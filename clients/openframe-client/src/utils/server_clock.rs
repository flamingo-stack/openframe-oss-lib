use std::sync::{Arc, Mutex, PoisonError};
use std::time::Duration;

use chrono::{DateTime, TimeDelta, Utc};

use super::boot_clock;

/// The backend's time, as it was when the last access token was issued, carried forward on the
/// boot clock: a wrong device clock, or one set while the agent runs, does not move it.
#[derive(Clone, Default)]
pub struct ServerClock(Arc<Mutex<Option<Anchor>>>);

#[derive(Clone, Copy)]
struct Anchor {
    server: DateTime<Utc>,
    boot: Duration,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ClockReading {
    /// The backend's time.
    pub now: DateTime<Utc>,
    /// The device clock minus the backend's: positive when the device clock is ahead.
    pub drift: TimeDelta,
}

impl ServerClock {
    /// The backend's time was `server` when the boot clock read `boot`.
    pub fn set(&self, server: DateTime<Utc>, boot: Duration) {
        *self.0.lock().unwrap_or_else(PoisonError::into_inner) = Some(Anchor { server, boot });
    }

    /// `None` until the first access token.
    pub fn read(&self) -> Option<ClockReading> {
        self.read_at(boot_clock::now(), Utc::now())
    }

    fn read_at(&self, boot: Duration, device: DateTime<Utc>) -> Option<ClockReading> {
        let anchor = (*self.0.lock().unwrap_or_else(PoisonError::into_inner))?;
        let elapsed = TimeDelta::from_std(boot.saturating_sub(anchor.boot)).ok()?;
        let now = anchor.server.checked_add_signed(elapsed)?;
        Some(ClockReading {
            now,
            drift: device - now,
        })
    }
}

#[cfg(test)]
#[path = "server_clock_tests.rs"]
mod tests;
