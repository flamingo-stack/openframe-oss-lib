use super::ToolCommandParamsResolver;
use crate::platform::DirectoryManager;
use crate::services::{AgentConfigurationService, InitialConfigurationService};
use tempfile::TempDir;

const FLEET: &str = "fleetmdm-agent";

fn resolver(dir: &TempDir) -> ToolCommandParamsResolver {
    let root = dir.path();
    let directories = DirectoryManager::with_custom_dirs(
        root.join("logs"),
        root.join("app_support"),
        root.join("secured"),
    );
    ToolCommandParamsResolver::new(
        directories.clone(),
        InitialConfigurationService::new(directories.clone()).unwrap(),
        AgentConfigurationService::new(directories).unwrap(),
    )
}

fn args(list: &[&str]) -> Vec<String> {
    list.iter().map(|s| s.to_string()).collect()
}

#[test]
fn the_enroll_secret_goes_to_a_file_and_off_the_command_line() {
    let dir = TempDir::new().unwrap();
    let resolver = resolver(&dir);
    let secret_file = resolver.enroll_secret_path(FLEET);

    let resolved = resolver
        .process(
            FLEET,
            args(&[
                "--fleet-url",
                "u",
                "--enroll-secret",
                "s3cret",
                "--disable-updates",
            ]),
        )
        .unwrap();

    assert_eq!(
        resolved,
        args(&[
            "--fleet-url",
            "u",
            "--enroll-secret-path",
            &secret_file.to_string_lossy(),
            "--disable-keystore",
            "--disable-updates",
        ])
    );
    assert_eq!(std::fs::read_to_string(&secret_file).unwrap(), "s3cret");
}

#[test]
fn a_changed_enroll_secret_replaces_the_file() {
    let dir = TempDir::new().unwrap();
    let resolver = resolver(&dir);

    for secret in ["old", "old", "new"] {
        resolver
            .process(FLEET, args(&["--enroll-secret", secret]))
            .unwrap();
        assert_eq!(
            std::fs::read_to_string(resolver.enroll_secret_path(FLEET)).unwrap(),
            secret
        );
    }
}

#[test]
fn args_without_an_enroll_secret_write_no_file() {
    let dir = TempDir::new().unwrap();
    let resolver = resolver(&dir);

    let resolved = resolver
        .process(FLEET, args(&["uuid", "--openframe-mode"]))
        .unwrap();

    assert_eq!(resolved, args(&["uuid", "--openframe-mode"]));
    assert!(!resolver.enroll_secret_path(FLEET).exists());
}
