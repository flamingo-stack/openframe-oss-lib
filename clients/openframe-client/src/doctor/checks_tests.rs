use super::*;

#[test]
fn free_space_is_read_from_the_disk_that_holds_the_path() {
    let cases = [
        (
            "the deepest mount point wins",
            "/data/openframe/logs",
            vec![("/", 1), ("/data/openframe", 3), ("/data", 2)],
            Some(3),
        ),
        (
            "a mount point that only shares the first letters does not count",
            "/database/openframe",
            vec![("/", 1), ("/data", 2)],
            Some(1),
        ),
        ("no disk holds it", "/openframe", vec![("/data", 2)], None),
        #[cfg(windows)]
        (
            "the drive letter case differs",
            r"c:\ProgramData\OpenFrame",
            vec![(r"C:\", 1), (r"D:\", 2)],
            Some(1),
        ),
    ];
    for (name, path, disks, expected) in cases {
        let disks = disks.iter().map(|&(mount, free)| (Path::new(mount), free));
        assert_eq!(available_at(Path::new(path), disks), expected, "{name}");
    }
}
