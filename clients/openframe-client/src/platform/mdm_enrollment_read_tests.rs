use super::read::enrollments_under;
use winreg::enums::HKEY_CURRENT_USER;
use winreg::RegKey;

struct TestKey {
    path: String,
    key: RegKey,
}

impl TestKey {
    fn create() -> Self {
        let path = format!(r"Software\OpenFrameTests\{}", uuid::Uuid::new_v4());
        let (key, _) = RegKey::predef(HKEY_CURRENT_USER)
            .create_subkey(&path)
            .unwrap();
        Self { path, key }
    }

    fn enrollment(&self, name: &str) -> RegKey {
        self.key.create_subkey(name).unwrap().0
    }
}

impl Drop for TestKey {
    fn drop(&mut self) {
        let _ = RegKey::predef(HKEY_CURRENT_USER).delete_subkey_all(&self.path);
    }
}

#[test]
fn only_an_enrollment_with_a_provider_counts() {
    let test = TestKey::create();
    let intune = test.enrollment("intune");
    intune.set_value("ProviderID", &"MS DM Server").unwrap();
    intune.set_value("EnrollmentType", &6u32).unwrap();
    intune.set_value("EnrollmentState", &1u32).unwrap();
    intune
        .set_value("DiscoveryServiceFullURL", &"https://mdm.test/discovery")
        .unwrap();
    test.enrollment("empty")
        .set_value("ProviderID", &"")
        .unwrap();
    test.enrollment("Context");

    let enrollments = enrollments_under(&test.key).unwrap();

    assert_eq!(enrollments.len(), 1);
    assert_eq!(enrollments[0].provider_id, "MS DM Server");
    assert_eq!(enrollments[0].enrollment_type, Some(6));
    assert_eq!(enrollments[0].enrollment_state, Some(1));
    assert_eq!(
        enrollments[0].discovery_url.as_deref(),
        Some("https://mdm.test/discovery")
    );
}

#[test]
fn an_enrollment_that_cannot_be_read_is_an_error_and_not_skipped() {
    let test = TestKey::create();
    test.enrollment("odd")
        .set_value("ProviderID", &1u32)
        .unwrap();

    assert!(enrollments_under(&test.key).is_err());
}
