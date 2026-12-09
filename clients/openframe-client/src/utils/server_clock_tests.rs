use super::*;

const SERVER: i64 = 1_796_855_400;

fn at(offset_minutes: i64) -> DateTime<Utc> {
    DateTime::from_timestamp(SERVER, 0).unwrap() + TimeDelta::minutes(offset_minutes)
}

fn boot(minutes: u64) -> Duration {
    Duration::from_secs(1_000 + minutes * 60)
}

#[test]
fn the_backends_time_is_unknown_before_the_first_token() {
    assert_eq!(ServerClock::default().read(), None);
}

#[test]
fn the_backends_time_goes_on_whatever_the_device_clock_says() {
    let clock = ServerClock::default();
    clock.set(at(0), boot(0));

    for (device, drift) in [(at(30), 0), (at(70), 40), (at(-90), -120)] {
        assert_eq!(
            clock.read_at(boot(30), device),
            Some(ClockReading {
                now: at(30),
                drift: TimeDelta::minutes(drift),
            })
        );
    }
}

#[test]
fn a_newer_token_replaces_the_backends_time() {
    let clock = ServerClock::default();
    clock.set(at(0), boot(0));
    clock.set(at(500), boot(10));

    assert_eq!(clock.read_at(boot(11), at(501)).unwrap().now, at(501));
}
