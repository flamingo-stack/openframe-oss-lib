use super::SharedTokenService;
use openframe_common::auth::shared_token;

#[test]
fn the_token_file_is_plain_under_token_key_free_and_encrypted_with_the_key_otherwise() {
    let dir = tempfile::tempdir().unwrap();
    let directories = crate::test_support::directories(&dir);
    std::fs::create_dir_all(directories.secured_dir()).unwrap();
    let file = directories.secured_dir().join(shared_token::FILE_NAME);

    SharedTokenService::new(directories.clone(), true)
        .update("token".into())
        .unwrap();
    assert_eq!(std::fs::read_to_string(&file).unwrap(), "token");

    SharedTokenService::new(directories, false)
        .update("token".into())
        .unwrap();
    let stored = std::fs::read_to_string(&file).unwrap();
    assert_ne!(stored, "token");
    assert_eq!(
        shared_token::decrypt(shared_token::KEY.as_bytes(), &stored).unwrap(),
        "token"
    );
}
