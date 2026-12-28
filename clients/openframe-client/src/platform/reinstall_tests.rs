use super::*;
use std::cell::RefCell;
use std::fs;
use std::path::PathBuf;

#[test]
fn a_stopped_update_gives_the_binary_from_before_back() {
    let dir = tempfile::tempdir().unwrap();
    let target = dir.path().join("openframe-client");
    fs::write(&target, "half an update").unwrap();
    fs::write(beside(&target, ".prev"), "old").unwrap();
    for _ in 0..2 {
        undo_update(&target).unwrap();
        assert_eq!(fs::read_to_string(&target).unwrap(), "old");
    }
}

#[cfg(target_os = "macos")]
#[tokio::test]
async fn the_new_binary_has_to_run_a_second_time() {
    let dir = tempfile::tempdir().unwrap();
    for (case, shell, second_run, passes) in [
        ("runs twice", "/bin/sh", "", true),
        (
            "fails the second time",
            "/bin/sh",
            "[ -e \"$0.ran\" ] && exit 1",
            false,
        ),
        ("cannot start", "/nonexistent/sh", "", false),
    ] {
        let binary = dir.path().join(case.replace(' ', "-"));
        let script =
            format!("#!{shell}\n{second_run}\ntouch \"$0.ran\"\necho openframe-client 1.0.0\n");
        fs::write(&binary, script).unwrap();

        let checked = check_new_binary(&binary, Duration::ZERO).await;

        assert_eq!(checked.is_ok(), passes, "{case}: {checked:?}");
        if case == "cannot start" {
            let error = checked.unwrap_err().to_string();
            assert_eq!(error, "The new binary does not run");
        }
    }
}

/// Records the steps and fails the one named.
struct Fake {
    steps: RefCell<Vec<&'static str>>,
    fails: &'static str,
}

impl Fake {
    fn failing(step: &'static str) -> Self {
        Self {
            steps: RefCell::default(),
            fails: step,
        }
    }

    fn step(&self, step: &'static str) -> Result<()> {
        self.steps.borrow_mut().push(step);
        if step == self.fails {
            bail!("{step} failed");
        }
        Ok(())
    }
}

impl Agent for Fake {
    async fn stop_updater(&self, _target: &Path) -> Result<bool> {
        self.step("stop updater").map(|()| false)
    }
    async fn forget_update(&self) -> Result<()> {
        self.step("forget update")
    }
    async fn stop(&self) -> Result<()> {
        self.step("stop")
    }
    async fn check(&self, _target: &Path) -> Result<()> {
        self.step("check")
    }
    async fn start(&self) -> Result<()> {
        self.step("start")
    }
}

/// An old binary at `target` and a new one staged next to it.
async fn staged() -> (tempfile::TempDir, PathBuf, BinarySwap) {
    let dir = tempfile::tempdir().unwrap();
    let new_exe = dir.path().join("downloaded");
    let target = dir.path().join("openframe-client");
    fs::write(&new_exe, "new").unwrap();
    fs::write(&target, "old").unwrap();
    let swap = BinarySwap::stage(&new_exe, &target).await.unwrap();
    (dir, target, swap)
}

#[tokio::test]
async fn a_new_binary_that_fails_its_check_gives_the_old_agent_back() {
    const BEFORE: [&str; 4] = ["stop updater", "stop", "stop updater", "forget update"];
    const PUT_BACK: [&str; 3] = ["stop updater", "stop", "start"];
    for (fails, installed, steps) in [
        ("nothing", "new", [&BEFORE[..], &["check"]].concat()),
        (
            "check",
            "old",
            [&BEFORE[..], &["check"], &PUT_BACK].concat(),
        ),
        ("forget update", "old", [&BEFORE[..], &PUT_BACK].concat()),
        // Nothing was swapped and the old agent may still run
        ("stop", "old", vec!["stop updater", "stop"]),
    ] {
        let (_dir, target, swap) = staged().await;
        let agent = Fake::failing(fails);
        let mut swap = Some(swap);

        let taken = take_over(&agent, &target, &mut swap).await;

        assert_eq!(taken.is_ok(), fails == "nothing", "{fails}: {taken:?}");
        assert_eq!(fs::read_to_string(&target).unwrap(), installed, "{fails}");
        assert_eq!(*agent.steps.borrow(), steps, "{fails}");
    }
}

#[tokio::test]
async fn an_agent_that_does_not_run_after_the_install_is_replaced_by_the_old_one() {
    for (installed, kept) in [
        (Ok(()), "new"),
        (Err(anyhow::anyhow!("does not run")), "old"),
    ] {
        let (_dir, target, mut swap) = staged().await;
        swap.apply().unwrap();
        let old = swap.old().to_path_buf();
        let agent = Fake::failing("nothing");
        let failed = installed.is_err();

        let settled = Replaced {
            target: target.clone(),
            swap: Some(swap),
        }
        .settle_with(&agent, installed)
        .await;

        assert_eq!(settled.is_err(), failed, "{settled:?}");
        assert_eq!(fs::read_to_string(&target).unwrap(), kept);
        assert!(!old.exists(), "the old binary is left as .replaced");
        let steps: &[&str] = if failed {
            &["stop updater", "stop", "start"]
        } else {
            &[]
        };
        assert_eq!(*agent.steps.borrow(), steps);
    }
}
