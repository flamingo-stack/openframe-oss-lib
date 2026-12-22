#[cfg(target_os = "macos")]
#[tokio::test]
async fn secured_becomes_owner_only_without_following_links() {
    use std::os::unix::fs::PermissionsExt;

    use crate::platform::DirectoryManager;

    let dir = tempfile::tempdir().unwrap();
    let secured = dir.path().join("secured");
    let outside = dir.path().join("outside");
    std::fs::create_dir(&secured).unwrap();
    std::fs::write(secured.join("agent_config.json"), "{}").unwrap();
    std::fs::write(&outside, "x").unwrap();
    std::os::unix::fs::symlink(&outside, secured.join("link")).unwrap();
    for path in [&secured, &secured.join("agent_config.json"), &outside] {
        std::fs::set_permissions(path, std::fs::Permissions::from_mode(0o755)).unwrap();
    }
    let directories = DirectoryManager::with_custom_dirs(
        dir.path().join("logs"),
        dir.path().to_path_buf(),
        secured.clone(),
    );
    let mode =
        |path: &std::path::Path| std::fs::metadata(path).unwrap().permissions().mode() & 0o777;

    for _ in 0..2 {
        super::apply(&directories).await.1.unwrap();

        assert_eq!(mode(&secured), 0o700);
        assert_eq!(mode(&secured.join("agent_config.json")), 0o600);
        assert_eq!(mode(&outside), 0o755);
    }
}

#[cfg(windows)]
mod windows {
    use std::os::windows::fs::OpenOptionsExt;
    use std::path::{Path, PathBuf};
    use std::process::Command;

    use windows::Win32::Storage::FileSystem::{
        FILE_FLAG_BACKUP_SEMANTICS, FILE_FLAG_OPEN_REPARSE_POINT, FILE_SHARE_MODE, FILE_SHARE_NONE,
        FILE_SHARE_READ, FILE_SHARE_WRITE,
    };

    use crate::platform::{DirectoryError, DirectoryManager};

    const ROOT_TOP: &str = "O:BAD:PAI(A;OICI;FA;;;SY)(A;OICI;FA;;;BA)(A;OICI;0x1200a9;;;BU)";
    const ROOT_DIR: &str = "O:BAD:AI(A;OICIID;FA;;;SY)(A;OICIID;FA;;;BA)(A;OICIID;0x1200a9;;;BU)";
    const ROOT_FILE: &str = "O:BAD:AI(A;ID;FA;;;SY)(A;ID;FA;;;BA)(A;ID;0x1200a9;;;BU)";
    const SECURED_TOP: &str = "O:BAD:PAI(A;OICI;FA;;;SY)(A;OICI;FA;;;BA)";
    const SECURED_FILE: &str = "O:BAD:AI(A;ID;FA;;;SY)(A;ID;FA;;;BA)";
    const USERS: &str = "*S-1-5-32-545";
    const TRUSTED_INSTALLER: &str =
        "*S-1-5-80-956008885-3418522649-1831038044-1853292631-2271478464";

    fn run(command: &mut Command) {
        assert!(command.status().unwrap().success(), "{command:?}");
    }

    fn icacls(path: &Path, args: &[&str]) {
        run(Command::new("icacls").arg(path).args(args));
    }

    fn mklink(args: &[&str], link: &Path, target: &Path) {
        run(Command::new("cmd")
            .args(["/c", "mklink"])
            .args(args)
            .arg(link)
            .arg(target));
    }

    fn sddl(path: &Path) -> String {
        let script = format!("(Get-Acl -LiteralPath '{}').Sddl", path.display());
        let output = Command::new("powershell")
            .args(["-NoProfile", "-Command", &script])
            .output()
            .unwrap();
        String::from_utf8_lossy(&output.stdout).trim().to_string()
    }

    // Owner and DACL only: the lock leaves the group alone.
    fn acl(path: &Path) -> String {
        let sddl = sddl(path);
        let owner = sddl.split("G:").next().unwrap();
        format!("{owner}{}", &sddl[sddl.find("D:").unwrap()..])
    }

    fn dacl(acl: &str) -> &str {
        &acl[acl.find("D:").unwrap()..]
    }

    // As the lock reports it, such as `BU`.
    fn owner(path: &Path) -> String {
        let acl = acl(path);
        acl[2..acl.find("D:").unwrap()].to_string()
    }

    // Held the way a user can hold a folder or link they opened before the lock.
    fn hold(path: &Path, share: FILE_SHARE_MODE) -> std::fs::File {
        std::fs::OpenOptions::new()
            .read(true)
            .share_mode(share.0)
            .custom_flags((FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OPEN_REPARSE_POINT).0)
            .open(path)
            .unwrap()
    }

    fn data_folder(dir: &Path, root: &Path) -> DirectoryManager {
        DirectoryManager::with_custom_dirs(
            dir.join("logs"),
            root.to_path_buf(),
            root.join("secured"),
        )
    }

    // Inherited ACEs and a non-admin owner, so any change the lock makes to it shows.
    fn outside(dir: &Path) -> (PathBuf, PathBuf) {
        let outside = dir.join("outside");
        let victim = outside.join("victim.txt");
        std::fs::create_dir_all(&outside).unwrap();
        std::fs::write(&victim, "x").unwrap();
        for path in [&outside, &victim] {
            icacls(path, &["/setowner", USERS]);
        }
        (outside, victim)
    }

    #[tokio::test]
    async fn lock_removes_links_and_leaves_their_targets_alone() {
        let dir = tempfile::tempdir().unwrap();
        let root = dir.path().join("root");
        let secured = root.join("secured");
        std::fs::create_dir_all(root.join("tool")).unwrap();
        std::fs::create_dir_all(&secured).unwrap();
        let (outside, victim) = outside(dir.path());
        let junctions = [
            root.join("link"),
            root.join("tool").join("link"),
            secured.join("link"),
        ];
        for link in &junctions {
            mklink(&["/J"], link, &outside);
        }
        let file_link = root.join("tool").join("file-link");
        mklink(&[], &file_link, &victim);
        let before = [acl(&outside), acl(&victim)];

        super::super::apply(&data_folder(dir.path(), &root))
            .await
            .1
            .unwrap();

        for link in junctions.iter().chain([&file_link]) {
            assert!(
                std::fs::symlink_metadata(link).is_err(),
                "{}",
                link.display()
            );
        }
        assert_eq!([acl(&outside), acl(&victim)], before);
        assert_eq!(std::fs::read_to_string(&victim).unwrap(), "x");
    }

    #[tokio::test]
    async fn lock_removes_what_users_planted_and_keeps_what_admins_and_system_wrote() {
        let dir = tempfile::tempdir().unwrap();
        let root = dir.path().join("root");
        let secured = root.join("secured");
        let tool = root.join("tool");
        let (outside, victim) = outside(dir.path());
        let mut removed = vec![];
        let mut kept = vec![];
        for (parent, file_acl) in [
            (&root, ROOT_FILE),
            (&tool, ROOT_FILE),
            (&secured, SECURED_FILE),
        ] {
            let folder = parent.join("planted");
            let denied = parent.join("denied");
            let hidden = folder.join("hidden.dll");
            let inside = denied.join("inside.dll");
            for path in [&folder, &denied] {
                std::fs::create_dir_all(path).unwrap();
            }
            for file in ["planted.txt", "version.dll"] {
                std::fs::write(parent.join(file), "x").unwrap();
                removed.push((parent.join(file), "BU".to_string()));
            }
            std::fs::write(&hidden, "").unwrap();
            std::fs::write(&inside, "").unwrap();
            // A planted folder goes whole, whoever owns what it holds.
            removed.push((inside.clone(), owner(&inside)));
            mklink(&["/J"], &folder.join("link"), &outside);
            icacls(
                &folder,
                &["/inheritance:r", "/grant:r", "*S-1-1-0:(OI)(CI)F"],
            );
            icacls(&hidden, &["/inheritance:r", "/grant:r", "*S-1-1-0:F"]);
            run(Command::new("attrib").args(["+h", "+s", "+r"]).arg(&hidden));
            for path in [
                &parent.join("planted.txt"),
                &parent.join("version.dll"),
                &folder,
                &hidden,
                &denied,
            ] {
                icacls(path, &["/setowner", USERS]);
            }
            icacls(&denied, &["/deny", "*S-1-1-0:(OI)(CI)F"]);
            removed.extend([
                (hidden, "BU".to_string()),
                (folder.join("link"), "link".to_string()),
                (folder, "BU".to_string()),
                (denied, "BU".to_string()),
            ]);
            // Kept: what this elevated process writes, and what has any other trusted owner.
            for (file, owner) in [
                ("written.dll", None),
                ("admin.dll", Some("*S-1-5-32-544")),
                ("system.dll", Some("*S-1-5-18")),
                ("installer.dll", Some(TRUSTED_INSTALLER)),
            ] {
                std::fs::write(parent.join(file), "x").unwrap();
                if let Some(owner) = owner {
                    icacls(&parent.join(file), &["/setowner", owner]);
                }
                kept.push((parent.join(file), file_acl));
            }
        }

        // Needs elevation, as the service and CI have.
        let (mut reported, result) = super::super::apply(&data_folder(dir.path(), &root)).await;
        result.unwrap();

        for (path, _) in &removed {
            assert!(
                std::fs::symlink_metadata(path).is_err(),
                "{}",
                path.display()
            );
        }
        reported.sort();
        removed.sort();
        assert_eq!(reported, removed);
        for (path, file_acl) in &kept {
            assert_eq!(acl(path), *file_acl, "{}", path.display());
            assert_eq!(std::fs::read_to_string(path).unwrap(), "x");
        }
        assert_eq!(acl(&tool), ROOT_DIR);
        assert_eq!(std::fs::read_to_string(&victim).unwrap(), "x");
    }

    #[tokio::test]
    async fn what_users_planted_and_the_lock_cannot_remove_stays_locked_and_is_reported() {
        for held in ["held.dll", "planted\\held.dll"] {
            let dir = tempfile::tempdir().unwrap();
            let root = dir.path().join("root");
            let folder = root.join("planted");
            std::fs::create_dir_all(&folder).unwrap();
            std::fs::create_dir_all(root.join("secured")).unwrap();
            let files = [
                "held.dll",
                "other.dll",
                "planted\\held.dll",
                "planted\\other.dll",
            ]
            .map(|file| root.join(file));
            for path in &files {
                std::fs::write(path, "x").unwrap();
            }
            for path in files.iter().chain([&folder]) {
                icacls(path, &["/setowner", USERS]);
            }
            let held = root.join(held);
            // No delete sharing, as a user's own process can open what it planted.
            let _held = hold(&held, FILE_SHARE_READ | FILE_SHARE_WRITE);

            let (_, result) = super::super::apply(&data_folder(dir.path(), &root)).await;

            let error = format!("{:#}", result.unwrap_err());
            assert!(error.contains(&held.display().to_string()), "{error}");
            assert_eq!(acl(&held), ROOT_FILE, "{}", held.display());
            let mut left = vec![&held];
            if held.starts_with(&folder) {
                assert_eq!(acl(&folder), ROOT_DIR);
                left.push(&folder);
            }
            for path in files.iter().chain([&folder]) {
                let exists = std::fs::symlink_metadata(path).is_ok();
                assert_eq!(exists, left.contains(&path), "{}", path.display());
            }
        }
    }

    #[tokio::test]
    async fn lock_replaces_a_pre_created_acl_and_keeps_secured_admin_only_in_any_spelling() {
        let dir = tempfile::tempdir().unwrap();
        let root = dir.path().join("root");
        let secured = root.join("SECURED");
        std::fs::create_dir_all(root.join("tool")).unwrap();
        std::fs::create_dir_all(&secured).unwrap();
        std::fs::write(secured.join("agent_config.json"), "{}").unwrap();
        icacls(&root, &["/grant", &format!("{USERS}:(OI)(CI)F")]);
        icacls(&secured, &["/grant", &format!("{USERS}:(OI)(CI)F")]);

        super::super::apply(&data_folder(dir.path(), &root))
            .await
            .1
            .unwrap();

        assert_eq!(acl(&root), ROOT_TOP);
        assert_eq!(acl(&root.join("tool")), ROOT_DIR);
        assert_eq!(acl(&secured), SECURED_TOP);
        assert_eq!(acl(&secured.join("agent_config.json")), SECURED_FILE);
        // What the agent writes after the lock inherits the same.
        std::fs::write(root.join("tool").join("later.dll"), "").unwrap();
        std::fs::write(secured.join("later.json"), "").unwrap();
        assert_eq!(
            dacl(&acl(&root.join("tool").join("later.dll"))),
            dacl(ROOT_FILE)
        );
        assert_eq!(dacl(&acl(&secured.join("later.json"))), dacl(SECURED_FILE));
    }

    #[tokio::test]
    async fn lock_replaces_a_root_junction_with_a_real_folder() {
        let dir = tempfile::tempdir().unwrap();
        let root = dir.path().join("root");
        let (outside, victim) = outside(dir.path());
        mklink(&["/J"], &root, &outside);
        let before = [acl(&outside), acl(&victim)];

        let (removed, result) = super::super::apply(&data_folder(dir.path(), &root)).await;
        result.unwrap();

        assert_eq!(removed, [(root.clone(), "link".to_string())]);
        let root_type = std::fs::symlink_metadata(&root).unwrap().file_type();
        assert!(root_type.is_dir() && !root_type.is_symlink());
        assert_eq!(acl(&root), ROOT_TOP);
        assert_eq!(acl(&root.join("secured")), SECURED_TOP);
        assert_eq!([acl(&outside), acl(&victim)], before);
        assert!(victim.exists() && !outside.join("secured").exists());
    }

    #[tokio::test]
    async fn lock_sets_folders_a_handle_holds_with_no_sharing() {
        for held in ["root", "secured", "tool"] {
            let dir = tempfile::tempdir().unwrap();
            let root = dir.path().join("root");
            let secured = root.join("secured");
            let tool = root.join("tool");
            std::fs::create_dir_all(&tool).unwrap();
            std::fs::create_dir_all(&secured).unwrap();
            std::fs::write(secured.join("agent_config.json"), "{}").unwrap();
            icacls(&root, &["/grant", &format!("{USERS}:(OI)(CI)F")]);
            let held_path = if held == "root" {
                root.clone()
            } else {
                root.join(held)
            };
            let _held = hold(&held_path, FILE_SHARE_NONE);

            // What lies in the held folder cannot be listed, so it is left for the next start.
            let _ = super::super::apply(&data_folder(dir.path(), &root)).await;

            assert_eq!(acl(&root), ROOT_TOP, "{held}");
            assert_eq!(acl(&secured), SECURED_TOP, "{held}");
            if held != "root" {
                assert_eq!(acl(&tool), ROOT_DIR, "{held}");
            }
            if held != "secured" {
                let file = acl(&secured.join("agent_config.json"));
                assert_eq!(file, SECURED_FILE, "{held}");
            }
        }
    }

    #[tokio::test]
    async fn a_held_link_at_the_data_folder_stops_the_health_check() {
        let dir = tempfile::tempdir().unwrap();
        let root = dir.path().join("root");
        let (outside, victim) = outside(dir.path());
        mklink(&["/J"], &root, &outside);
        let before = [acl(&outside), acl(&victim)];
        let _held = hold(&root, FILE_SHARE_READ | FILE_SHARE_WRITE);
        let directories = data_folder(dir.path(), &root);

        assert!(super::super::apply(&directories).await.1.is_err());
        let checked = directories.perform_health_check();

        assert!(
            matches!(checked, Err(DirectoryError::Link(_))),
            "{checked:?}"
        );
        assert!(std::fs::symlink_metadata(&root)
            .unwrap()
            .file_type()
            .is_symlink());
        assert_eq!([acl(&outside), acl(&victim)], before);
        let entries: Vec<_> = std::fs::read_dir(&outside).unwrap().collect();
        assert_eq!(entries.len(), 1, "{entries:?}");
    }
}
