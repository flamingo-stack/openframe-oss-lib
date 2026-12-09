use std::time::Duration;

/// Time since boot on a clock that keeps counting through sleep and hibernation. `Instant` does not on macOS
/// (`CLOCK_UPTIME_RAW`) and Linux (`CLOCK_MONOTONIC`), so a deadline kept on it would slip by the length of every nap.
#[cfg(any(target_os = "linux", target_vendor = "apple"))]
pub fn now() -> Duration {
    // Linux counts sleep on CLOCK_BOOTTIME; Apple's CLOCK_MONOTONIC does too (only CLOCK_UPTIME_RAW stops).
    #[cfg(target_os = "linux")]
    let id = libc::CLOCK_BOOTTIME;
    #[cfg(target_vendor = "apple")]
    let id = libc::CLOCK_MONOTONIC;
    let mut ts = libc::timespec {
        tv_sec: 0,
        tv_nsec: 0,
    };
    // SAFETY: `ts` is a valid out-pointer for the duration of the call and `id` is a supported clock.
    let rc = unsafe { libc::clock_gettime(id, &mut ts) };
    debug_assert_eq!(rc, 0, "clock_gettime failed");
    Duration::new(
        ts.tv_sec.max(0) as u64,
        ts.tv_nsec.clamp(0, 999_999_999) as u32,
    )
}

/// `Instant` is `QueryPerformanceCounter`, which Windows documents as counting through standby and hibernation.
#[cfg(not(any(target_os = "linux", target_vendor = "apple")))]
pub fn now() -> Duration {
    use std::sync::OnceLock;
    use std::time::Instant;
    static START: OnceLock<Instant> = OnceLock::new();
    START.get_or_init(Instant::now).elapsed()
}
