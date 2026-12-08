use windows::Win32::System::UpdateAgent as wua;

use super::*;
use crate::platform::os_updates::windows::fixtures::lock_wua_reader;

#[test]
fn the_codes_match_the_windows_headers() {
    assert_eq!(WU_E_OPERATIONINPROGRESS, wua::WU_E_OPERATIONINPROGRESS.0);
    assert_eq!(WU_E_INSTALL_NOT_ALLOWED, wua::WU_E_INSTALL_NOT_ALLOWED.0);
    assert_eq!(
        WU_E_UH_NEEDANOTHERDOWNLOAD,
        wua::WU_E_UH_NEEDANOTHERDOWNLOAD.0
    );
    for (code, name) in [
        (wua::orcNotStarted, OperationResult::NotStarted),
        (wua::orcInProgress, OperationResult::InProgress),
        (wua::orcSucceeded, OperationResult::Succeeded),
        (
            wua::orcSucceededWithErrors,
            OperationResult::SucceededWithErrors,
        ),
        (wua::orcFailed, OperationResult::Failed),
        (wua::orcAborted, OperationResult::Aborted),
    ] {
        assert_eq!(OperationResult::from_code(code.0), Some(name));
    }
    assert_eq!(OperationResult::from_code(6), None);
}

#[test]
#[ignore = "searches the live Windows Update agent offline; read-only, run explicitly with --ignored"]
fn an_offline_search_by_id_finds_every_offered_update_in_one_call() {
    let _reader = lock_wua_reader();
    let offered: Vec<UpdateId> = super::super::wua::read()
        .applicable
        .expect("the inventory reads the offered updates")
        .updates
        .iter()
        .map(|update| UpdateId::new(&update.update_id, update.revision))
        .collect();

    let mut session = System.open_session().expect("a session opens");
    let found = session
        .find(&offered, Source::Cache)
        .expect("the search answers");

    let mut found_ids: Vec<String> = found.iter().map(|f| f.id.to_string()).collect();
    let mut offered_ids: Vec<String> = offered.iter().map(ToString::to_string).collect();
    found_ids.sort();
    offered_ids.sort();
    assert_eq!(found_ids, offered_ids);
    assert!(found.iter().all(|f| !f.is_installed));
}
