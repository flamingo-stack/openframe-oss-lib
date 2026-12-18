use super::*;

#[test]
fn a_running_process_reports_its_image() {
    let image = image_path(std::process::id()).unwrap().unwrap();
    assert_eq!(image, std::env::current_exe().unwrap());
}

#[test]
fn a_process_that_exited_is_gone() {
    let mut child = std::process::Command::new("cmd")
        .args(["/C", "exit"])
        .spawn()
        .unwrap();
    let pid = child.id();
    child.wait().unwrap();
    drop(child);

    assert_eq!(image_path(pid).unwrap(), None);
}

#[test]
fn a_process_that_exited_while_a_handle_keeps_it_is_gone() {
    let mut child = std::process::Command::new("cmd")
        .args(["/C", "exit"])
        .spawn()
        .unwrap();
    child.wait().unwrap();

    assert_eq!(image_path(child.id()).unwrap(), None);
}
