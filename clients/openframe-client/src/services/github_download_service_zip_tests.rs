use super::zip_entry_matches;

#[test]
fn exact_name_matches_ignoring_case() {
    assert!(zip_entry_matches(
        "openframe-client.exe",
        "openframe-client.exe"
    ));
    assert!(zip_entry_matches(
        "OpenFrame-Client.EXE",
        "openframe-client.exe"
    ));
}

#[test]
fn name_that_only_ends_with_the_target_is_rejected() {
    assert!(!zip_entry_matches(
        "evil-openframe-client.exe",
        "openframe-client.exe"
    ));
    assert!(!zip_entry_matches(
        "sub/openframe-client.exe",
        "openframe-client.exe"
    ));
    assert!(!zip_entry_matches(
        "sub\\openframe-client.exe",
        "openframe-client.exe"
    ));
}

#[test]
fn nested_target_matches_with_either_separator() {
    assert!(zip_entry_matches("bin/fleet.exe", "bin/fleet.exe"));
    assert!(zip_entry_matches("bin\\fleet.exe", "bin/fleet.exe"));
    assert!(zip_entry_matches("bin/fleet.exe", "bin\\fleet.exe"));
    assert!(!zip_entry_matches("fleet.exe", "bin/fleet.exe"));
}

#[test]
fn current_dir_prefix_is_ignored() {
    assert!(zip_entry_matches("./fleet.exe", "fleet.exe"));
    assert!(zip_entry_matches("fleet.exe", "./fleet.exe"));
}

#[test]
fn parent_and_drive_entries_do_not_match_a_bare_target() {
    assert!(!zip_entry_matches("../fleet.exe", "fleet.exe"));
    assert!(!zip_entry_matches("C:\\fleet.exe", "fleet.exe"));
}

#[test]
fn leading_slash_is_ignored_like_an_empty_part() {
    assert!(zip_entry_matches("/fleet.exe", "fleet.exe"));
}

#[test]
fn empty_target_matches_nothing() {
    assert!(!zip_entry_matches("", ""));
    assert!(!zip_entry_matches("./", "."));
}

#[cfg(target_os = "windows")]
mod extract {
    use crate::platform::DmgExtractor;
    use crate::services::github_download_service::GithubDownloadService;
    use bytes::Bytes;
    use std::io::Write;

    fn zip_of(entries: &[(&str, Option<&[u8]>)]) -> Bytes {
        let mut archive = zip::ZipWriter::new(std::io::Cursor::new(Vec::new()));
        let options = zip::write::SimpleFileOptions::default();
        for (name, contents) in entries {
            match contents {
                Some(contents) => {
                    archive.start_file(*name, options).unwrap();
                    archive.write_all(contents).unwrap();
                }
                None => archive.add_directory(*name, options).unwrap(),
            }
        }
        Bytes::from(archive.finish().unwrap().into_inner())
    }

    fn extract(archive: Bytes, target: &str) -> anyhow::Result<Bytes> {
        GithubDownloadService::new(
            reqwest::Client::new(),
            reqwest::Client::new(),
            DmgExtractor::new(),
        )
        .extract_from_zip(archive, target)
    }

    #[test]
    fn directory_entries_are_skipped_and_the_file_contents_returned() {
        let archive = zip_of(&[
            ("fleet.exe/", None),
            ("fleet-osqueryd.exe", Some(b"wrong")),
            ("fleet.exe", Some(b"right")),
        ]);

        assert_eq!(
            extract(archive, "fleet.exe").unwrap(),
            Bytes::from_static(b"right")
        );
    }

    #[test]
    fn an_entry_that_cannot_be_opened_does_not_block_the_target() {
        let mut archive =
            zip_of(&[("fleet.exe", Some(b"right")), ("locked.bin", Some(b"x"))]).to_vec();
        for (signature, flags_at, name_at) in [(b"PK\x03\x04", 6, 30), (b"PK\x01\x02", 8, 46)] {
            let header = (0..archive.len() - name_at)
                .find(|&i| {
                    archive[i..].starts_with(signature)
                        && archive[i + name_at..].starts_with(b"locked.bin")
                })
                .unwrap();
            archive[header + flags_at] |= 1;
        }

        assert_eq!(
            extract(Bytes::from(archive), "fleet.exe").unwrap(),
            Bytes::from_static(b"right")
        );
    }

    #[test]
    fn two_matching_entries_are_rejected() {
        let archive = zip_of(&[("Fleet.exe", Some(b"one")), ("fleet.exe", Some(b"two"))]);

        let error = extract(archive, "fleet.exe").unwrap_err().to_string();

        assert!(error.contains("more than one ZIP entry"), "{error}");
    }

    #[test]
    fn missing_file_error_lists_escaped_and_shortened_names_on_one_line() {
        let long_name = "a".repeat(200);
        let archive = zip_of(&[
            ("evil\nfleet.exe", Some(b"x")),
            (long_name.as_str(), Some(b"y")),
        ]);

        let error = extract(archive, "fleet.exe").unwrap_err().to_string();

        assert!(!error.contains('\n'), "{error}");
        assert!(error.contains(r#""evil\nfleet.exe""#), "{error}");
        assert!(
            error.contains(&format!("\"{}\"", "a".repeat(64))),
            "{error}"
        );
        assert!(!error.contains(&"a".repeat(65)), "{error}");
    }
}
