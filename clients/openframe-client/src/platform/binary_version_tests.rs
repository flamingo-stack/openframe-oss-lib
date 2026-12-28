use super::*;

const LIMIT: Duration = Duration::from_secs(10);

fn v(version: &str) -> Version {
    Version::parse(version).unwrap()
}

#[test]
fn the_version_is_read_from_the_first_line_clap_prints() {
    assert_eq!(
        parse_reported_version("openframe-client 1.5.107\n"),
        Some(v("1.5.107"))
    );
    assert_eq!(
        parse_reported_version("\r\n  openframe-client v1.5.107+b2 \r\n"),
        Some(v("1.5.107+b2"))
    );
    assert_eq!(parse_reported_version("openframe-client dev"), None);
    assert_eq!(parse_reported_version("openframe-agent-lib 0.1.0"), None);
    assert_eq!(
        parse_reported_version("warning: something\nopenframe-client 1.5.107"),
        None
    );
}

#[tokio::test]
async fn a_binary_that_cannot_be_run_reports_no_version() {
    let dir = tempfile::tempdir().unwrap();
    let missing = dir.path().join("openframe-client");
    let not_a_binary = dir.path().join("openframe-update-staged");
    std::fs::write(&not_a_binary, b"not an executable format").unwrap();

    assert_eq!(reported_version(&missing, LIMIT).await.unwrap(), None);
    // some platforms hand an unknown format to sh, which fails: an error there, not a failed start
    let garbage = reported_version(&not_a_binary, LIMIT).await;
    assert_eq!(garbage.ok().flatten(), None);
}

#[cfg(windows)]
#[tokio::test]
async fn a_binary_that_fails_to_load_its_dlls_is_an_error_with_the_exit_code() {
    let dir = tempfile::tempdir().unwrap();
    let binary = dir.path().join("openframe-update-staged.cmd");
    std::fs::write(&binary, "@exit -1073741502\r\n").unwrap();

    let err = reported_version(&binary, LIMIT).await.unwrap_err();

    assert!(format!("{err:#}").contains("0xc0000142"), "{err:#}");
}

#[cfg(unix)]
mod unix {
    use super::*;
    use std::path::PathBuf;
    use std::time::Instant;
    use tempfile::TempDir;

    /// A stand-in for the staged binary, written like the stager writes it: without the executable bit.
    fn staged(dir: &TempDir, body: &str) -> PathBuf {
        let path = dir.path().join("openframe-update-staged");
        std::fs::write(&path, format!("#!/bin/sh\n{body}\n")).unwrap();
        path
    }

    #[tokio::test]
    async fn the_binary_is_made_executable_and_asked_for_its_version() {
        let dir = tempfile::tempdir().unwrap();
        let binary = staged(
            &dir,
            r#"[ "$1" = "--version" ] || exit 9
echo "openframe-client v1.5.107+build.9""#,
        );

        assert_eq!(
            reported_version(&binary, LIMIT).await.unwrap(),
            Some(v("1.5.107+build.9"))
        );
    }

    #[tokio::test]
    async fn a_dev_build_runs_but_has_no_version() {
        let dir = tempfile::tempdir().unwrap();
        let binary = staged(&dir, "echo \"openframe-client dev\"");

        assert!(version_output(&binary, LIMIT).await.unwrap().is_some());
        assert_eq!(reported_version(&binary, LIMIT).await.unwrap(), None);
    }

    #[tokio::test]
    async fn a_failing_or_crashing_binary_is_an_error_even_after_printing_a_version() {
        let dir = tempfile::tempdir().unwrap();
        for (end, status) in [("exit 3", "exit status: 3"), ("kill -9 $$", "signal: 9")] {
            let binary = staged(
                &dir,
                &format!("echo \"openframe-client 1.5.103\"; echo boom >&2; {end}"),
            );

            let err = reported_version(&binary, LIMIT).await.unwrap_err();

            let reason = format!("{err:#}");
            assert!(reason.contains(status), "{reason}");
            assert!(reason.contains("boom"), "{reason}");
        }
    }

    #[tokio::test]
    async fn a_hanging_binary_is_given_up_at_the_deadline() {
        let dir = tempfile::tempdir().unwrap();
        let binary = staged(&dir, "exec sleep 30");

        let started = Instant::now();
        assert_eq!(
            reported_version(&binary, Duration::from_millis(500))
                .await
                .unwrap(),
            None
        );

        assert!(started.elapsed() < Duration::from_secs(10));
    }
}
