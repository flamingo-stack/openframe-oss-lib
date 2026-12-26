use std::path::PathBuf;

use anyhow::Result;

use super::DirectoryManager;

/// What a lock run found, each by its path and the SID of the non-administrator that owned it, or `None` for a link it removed, and the run's first error.
pub type Locked = (Vec<(PathBuf, Option<String>)>, Result<()>);

/// Paths a run logs one by one; the rest only as a count.
const LOGGED_ENTRIES: usize = 20;

/// The agent's files in `secured` that hold its secrets, locked by name when another handle keeps the folder from being listed.
#[cfg(windows)]
const STATE_FILES: [&str; 4] = [
    openframe_common::auth::shared_token::FILE_NAME,
    crate::services::AgentConfigurationService::FILE_NAME,
    crate::services::InitialConfigurationService::FILE_NAME,
    crate::services::InstalledToolsService::FILE_NAME,
];

/// Leaves `secured` to root, SYSTEM and Administrators; on Windows also stops users writing anywhere in the data folder.
pub async fn apply(directories: &DirectoryManager) -> Locked {
    // Dev mode keeps everything in the developer's own folder, which a lock would take from them.
    if directories.is_development_mode() {
        return (vec![], Ok(()));
    }
    #[cfg(target_os = "macos")]
    {
        (vec![], macos::apply(directories.secured_dir()))
    }
    #[cfg(windows)]
    {
        let root = directories.app_support_dir().to_path_buf();
        let secured = directories.secured_dir().to_path_buf();
        tokio::task::spawn_blocking(move || {
            windows::apply(&root, &secured, windows::Depth::Full, &|| {
                std::thread::sleep(windows::LIST_PAUSE)
            })
        })
        .await
        .unwrap_or_else(|e| (vec![], Err(e.into())))
    }
    #[cfg(target_os = "linux")]
    {
        let _ = directories;
        (vec![], Ok(()))
    }
}

/// On this thread, only what logging setup writes in: the data folder, `secured` and the logs folder with its entries; the rest waits for [`apply`] once the service runs.
#[cfg(windows)]
pub fn apply_top(directories: &DirectoryManager) -> Locked {
    if directories.is_development_mode() {
        return (vec![], Ok(()));
    }
    windows::apply(
        directories.app_support_dir(),
        directories.secured_dir(),
        windows::Depth::Logs(directories.logs_dir()),
        &|| {},
    )
}

/// Logs what a run found, the first [`LOGGED_ENTRIES`] by path, and its error.
pub fn log((found, result): &Locked) {
    for (path, owner) in found.iter().take(LOGGED_ENTRIES) {
        match owner {
            Some(owner) => tracing::warn!(
                "Locked an entry a non-administrator owned in the data folder: {} ({})",
                path.display(),
                owner
            ),
            None => tracing::warn!("Removed a link from the data folder: {}", path.display()),
        }
    }
    if let Some(more) = found.len().checked_sub(LOGGED_ENTRIES).filter(|n| *n > 0) {
        tracing::warn!("Locked or removed {more} more entries in the data folder");
    }
    if let Err(e) = result {
        tracing::error!("Failed to lock the data folder: {:#}", e);
    }
}

#[cfg(target_os = "macos")]
mod macos {
    use std::fs::{self, Permissions};
    use std::io::ErrorKind;
    use std::os::unix::fs::PermissionsExt;
    use std::path::Path;

    use anyhow::Result;

    // The folder is root-owned (the directory health check refuses anything else), so its mode is the lock.
    pub(super) fn apply(secured: &Path) -> Result<()> {
        fs::set_permissions(secured, Permissions::from_mode(0o700))?;
        for entry in fs::read_dir(secured)?.flatten() {
            if entry.file_type().is_ok_and(|t| t.is_symlink()) {
                continue;
            }
            match fs::set_permissions(entry.path(), Permissions::from_mode(0o600)) {
                Err(e) if e.kind() != ErrorKind::NotFound => return Err(e.into()),
                _ => {}
            }
        }
        Ok(())
    }
}

#[cfg(windows)]
mod windows {
    use std::ffi::{OsStr, OsString};
    use std::fs::{File, OpenOptions};
    use std::io::ErrorKind;
    use std::os::windows::ffi::{OsStrExt, OsStringExt};
    use std::os::windows::fs::OpenOptionsExt;
    use std::os::windows::io::{AsRawHandle, FromRawHandle, OwnedHandle};
    use std::path::{Path, PathBuf};

    use anyhow::{bail, ensure, Context, Result};
    use windows::core::{PCWSTR, PWSTR};
    use windows::Wdk::Foundation::OBJECT_ATTRIBUTES;
    use windows::Wdk::Storage::FileSystem::{
        NtOpenFile, FILE_OPEN_FOR_BACKUP_INTENT, FILE_OPEN_REPARSE_POINT,
        FILE_SYNCHRONOUS_IO_NONALERT,
    };
    use windows::Win32::Foundation::{
        LocalFree, RtlNtStatusToDosError, BOOLEAN, ERROR_NO_MORE_FILES, HANDLE, HLOCAL,
        UNICODE_STRING,
    };
    use windows::Win32::Security::Authorization::{
        ConvertSecurityDescriptorToStringSecurityDescriptorW, SDDL_REVISION_1,
    };
    use windows::Win32::Security::{
        AdjustTokenPrivileges, GetKernelObjectSecurity, ImpersonateSelf, LookupPrivilegeValueW,
        RevertToSelf, SecurityImpersonation, SetKernelObjectSecurity, DACL_SECURITY_INFORMATION,
        OWNER_SECURITY_INFORMATION, PSECURITY_DESCRIPTOR, SE_BACKUP_NAME, SE_PRIVILEGE_ENABLED,
        SE_RESTORE_NAME, SE_TAKE_OWNERSHIP_NAME, TOKEN_ADJUST_PRIVILEGES, TOKEN_PRIVILEGES,
    };
    use windows::Win32::Storage::FileSystem::{
        FileAttributeTagInfo, FileDispositionInfo, FileDispositionInfoEx, FileIdBothDirectoryInfo,
        FileIdType, GetFileInformationByHandle, GetFileInformationByHandleEx, OpenFileById,
        SetFileInformationByHandle, BY_HANDLE_FILE_INFORMATION, DELETE, FILE_ATTRIBUTE_DIRECTORY,
        FILE_ATTRIBUTE_REPARSE_POINT, FILE_ATTRIBUTE_TAG_INFO, FILE_DISPOSITION_FLAG_DELETE,
        FILE_DISPOSITION_FLAG_IGNORE_READONLY_ATTRIBUTE, FILE_DISPOSITION_FLAG_POSIX_SEMANTICS,
        FILE_DISPOSITION_INFO, FILE_DISPOSITION_INFO_EX, FILE_DISPOSITION_INFO_EX_FLAGS,
        FILE_FLAG_BACKUP_SEMANTICS, FILE_FLAG_OPEN_REPARSE_POINT, FILE_ID_BOTH_DIR_INFO,
        FILE_ID_DESCRIPTOR, FILE_ID_DESCRIPTOR_0, FILE_LIST_DIRECTORY, FILE_READ_ATTRIBUTES,
        FILE_SHARE_DELETE, FILE_SHARE_READ, FILE_SHARE_WRITE, READ_CONTROL, SYNCHRONIZE, WRITE_DAC,
        WRITE_OWNER,
    };
    use windows::Win32::System::Threading::{GetCurrentThread, OpenThreadToken};
    use windows::Win32::System::IO::IO_STATUS_BLOCK;

    use crate::utils::windows_helpers::SecurityDescriptor;

    // No data access, so no share mode another handle holds can refuse the open.
    const FILE_ACCESS: u32 =
        FILE_READ_ATTRIBUTES.0 | READ_CONTROL.0 | WRITE_DAC.0 | WRITE_OWNER.0 | SYNCHRONIZE.0;
    const DIR_ACCESS: u32 = FILE_ACCESS | FILE_LIST_DIRECTORY.0;
    const DELETE_ACCESS: u32 = FILE_READ_ATTRIBUTES.0 | DELETE.0 | SYNCHRONIZE.0;
    // IsReparseTagNameSurrogate: junctions, symbolic links and the other tags that redirect a path.
    const NAME_SURROGATE: u32 = 0x2000_0000;
    // SYSTEM, Administrators and TrustedInstaller: what the agent, an elevated installer and the tools write gets one of these.
    const TRUSTED_OWNERS: [&str; 3] = [
        "SY",
        "BA",
        "S-1-5-80-956008885-3418522649-1831038044-1853292631-2271478464",
    ];

    /// Owner and DACL for the top folder of a region and for what lies below it.
    struct Acl {
        top: SecurityDescriptor,
        dir: SecurityDescriptor,
        file: SecurityDescriptor,
    }

    impl Acl {
        // Below the top, the ACEs Windows itself would have each entry inherit.
        fn new(aces: &[&str]) -> Result<Self> {
            let sddl = |control: &str, flags: &str| {
                let aces: String = aces
                    .iter()
                    .map(|ace| format!("(A;{flags};{ace})"))
                    .collect();
                SecurityDescriptor::from_sddl(&format!("O:BAD:{control}{aces}"))
            };
            // AR as well, or the auto-inherited flag is not stored and what is created later does not get it either.
            Ok(Self {
                top: sddl("PARAI", "OICI")?,
                dir: sddl("ARAI", "OICIID")?,
                file: sddl("ARAI", "ID")?,
            })
        }
    }

    /// What a run locks below the data folder and `secured` themselves.
    pub(super) enum Depth<'a> {
        Full,
        /// Only the logs folder and its own entries, when it lies in the data folder.
        Logs(&'a Path),
    }

    /// Passes over the folders another handle kept from being listed, such as an antivirus scan, in a full run.
    const LIST_ATTEMPTS: u32 = 3;
    pub(super) const LIST_PAUSE: std::time::Duration = std::time::Duration::from_secs(1);

    pub(super) fn apply(
        root: &Path,
        secured: &Path,
        depth: Depth,
        between_attempts: &dyn Fn(),
    ) -> super::Locked {
        let mut found = vec![];
        let result = walk(root, secured, depth, between_attempts, &mut found);
        (found, result)
    }

    // Every entry is opened by its file id, or by its name in an open parent, so no path is resolved again and no link is followed.
    fn walk(
        root: &Path,
        secured: &Path,
        depth: Depth,
        between_attempts: &dyn Fn(),
        found: &mut Vec<(PathBuf, Option<String>)>,
    ) -> Result<()> {
        ensure!(
            secured.parent() == Some(root),
            "{} is not directly in {}",
            secured.display(),
            root.display()
        );
        let _privileges = Privileges::enable()?;
        let root_acl = Acl::new(&["FA;;;SY", "FA;;;BA", "0x1200a9;;;BU"])?;
        let secured_acl = Acl::new(&["FA;;;SY", "FA;;;BA"])?;

        let root_dir = real_dir(root, found)?;
        set(&root_dir, &root_acl.top).with_context(|| format!("cannot lock {}", root.display()))?;
        // Only now: with the root locked, users can no longer add or swap its entries.
        let secured_dir = real_dir(secured, found)?;
        set(&secured_dir, &secured_acl.top)
            .with_context(|| format!("cannot lock {}", secured.display()))?;
        let secured_id = file_id(&secured_dir)?;

        let full = matches!(depth, Depth::Full);
        // `secured` is walked on its own, so a root that cannot be listed still leaves it locked.
        let mut dirs = match depth {
            Depth::Full => vec![
                (file_id(&root_dir)?, &root_acl, root.to_path_buf()),
                (secured_id, &secured_acl, secured.to_path_buf()),
            ],
            Depth::Logs(logs) if logs.parent() == Some(root) => {
                let logs_dir = real_dir(logs, found)?;
                set(&logs_dir, &root_acl.dir)
                    .with_context(|| format!("cannot lock {}", logs.display()))?;
                vec![(file_id(&logs_dir)?, &root_acl, logs.to_path_buf())]
            }
            Depth::Logs(_) => vec![],
        };
        let mut results = vec![];
        let mut attempt = 1;
        loop {
            let mut unlisted = vec![];
            while let Some((dir_id, region, dir_path)) = dirs.pop() {
                let listed =
                    open_id(&root_dir, dir_id, DIR_ACCESS).and_then(|dir| Ok((list(&dir)?, dir)));
                let (entries, dir) = match listed {
                    Ok(listed) => listed,
                    Err(e) => {
                        unlisted.push((dir_id, region, dir_path, e));
                        continue;
                    }
                };
                for (id, is_dir, name) in entries.into_iter().filter(|(id, ..)| *id != secured_id) {
                    let acl = if is_dir { &region.dir } else { &region.file };
                    let path = dir_path.join(name);
                    match lock(&dir, id, is_dir, &path, acl, found) {
                        Ok(true) if full => dirs.push((id, region, path)),
                        Ok(_) => {}
                        Err(e) => results.push(
                            Err(e).with_context(|| format!("cannot lock {}", path.display())),
                        ),
                    }
                }
            }
            if unlisted.is_empty() {
                break;
            }
            if full && attempt < LIST_ATTEMPTS {
                attempt += 1;
                between_attempts();
                dirs = unlisted
                    .into_iter()
                    .map(|(id, region, path, _)| (id, region, path))
                    .collect();
                continue;
            }
            for (dir_id, _, dir_path, e) in unlisted {
                if dir_id == secured_id {
                    results.extend(lock_state_files(&secured_dir, secured, &secured_acl, found));
                }
                results.push(Err(e).with_context(|| format!("cannot list {}", dir_path.display())));
            }
            break;
        }
        results.into_iter().collect()
    }

    // Opening a child by its name is not refused by a handle on its folder, whatever that handle shares.
    fn lock_state_files(
        secured_dir: &File,
        secured: &Path,
        acl: &Acl,
        found: &mut Vec<(PathBuf, Option<String>)>,
    ) -> Vec<Result<()>> {
        let mut results = vec![];
        for name in super::STATE_FILES {
            let path = secured.join(name);
            let locked = open_child(
                secured_dir,
                name.as_ref(),
                FILE_READ_ATTRIBUTES.0 | SYNCHRONIZE.0,
            )
            .and_then(|entry| Ok((file_id(&entry)?, entry.metadata()?.is_dir())))
            .and_then(|(id, is_dir)| {
                let entry_acl = if is_dir { &acl.dir } else { &acl.file };
                lock(secured_dir, id, is_dir, &path, entry_acl, found)
            });
            match locked {
                Err(e) if not_found(&e) => {}
                locked => results.push(
                    locked
                        .map(drop)
                        .with_context(|| format!("cannot lock {}", path.display())),
                ),
            }
        }
        results
    }

    /// Deletes the entry if it is a link; otherwise sets its owner and DACL and records it if a non-administrator owned it. True for a folder to walk into.
    pub(super) fn lock(
        parent: &File,
        id: i64,
        is_dir: bool,
        path: &Path,
        acl: &SecurityDescriptor,
        found: &mut Vec<(PathBuf, Option<String>)>,
    ) -> Result<bool> {
        let name = path.file_name().unwrap_or_default();
        // Any handle on the volume serves to open by id; the tools keep writing while the lock runs.
        let entry = match open_id(parent, id, FILE_ACCESS) {
            Err(_) if gone(parent, name, id) => return Ok(false),
            entry => entry?,
        };
        if !is_link(&entry)? {
            let owner = owner(&entry)?;
            set(&entry, acl)?;
            if !TRUSTED_OWNERS.contains(&owner.as_str()) {
                found.push((path.to_path_buf(), Some(owner)));
            }
            return Ok(is_dir);
        }
        drop(entry);
        // A handle opened by file id cannot delete, so the link is opened again by its name in the parent.
        let link = match open_child(parent, name, DELETE_ACCESS) {
            Err(e) if not_found(&e) => return Ok(false),
            link => link?,
        };
        ensure!(
            file_id(&link)? == id && is_link(&link)?,
            "it changed while being locked"
        );
        delete(link)?;
        found.push((path.to_path_buf(), None));
        Ok(false)
    }

    /// Opens the folder at `path`, first replacing a link there with a real folder.
    fn real_dir(path: &Path, found: &mut Vec<(PathBuf, Option<String>)>) -> Result<File> {
        let mut replaced = false;
        loop {
            match open_path(path, FILE_ACCESS) {
                Ok(dir) if !is_link(&dir)? => return Ok(dir),
                Ok(_) if replaced => bail!("{} is a link again", path.display()),
                Ok(link) => {
                    drop(link);
                    delete(open_path(path, DELETE_ACCESS)?)
                        .with_context(|| format!("cannot remove the link {}", path.display()))?;
                    found.push((path.to_path_buf(), None));
                }
                Err(e) if e.kind() == ErrorKind::NotFound && !replaced => {}
                Err(e) => return Err(e).with_context(|| format!("cannot open {}", path.display())),
            }
            replaced = true;
            std::fs::create_dir(path)
                .with_context(|| format!("cannot create {}", path.display()))?;
        }
    }

    fn open_path(path: &Path, access: u32) -> std::io::Result<File> {
        OpenOptions::new()
            .access_mode(access)
            .share_mode((FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE).0)
            .custom_flags((FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OPEN_REPARSE_POINT).0)
            .open(path)
    }

    fn open_id(volume: &File, id: i64, access: u32) -> Result<File> {
        let descriptor = FILE_ID_DESCRIPTOR {
            dwSize: std::mem::size_of::<FILE_ID_DESCRIPTOR>() as u32,
            Type: FileIdType,
            Anonymous: FILE_ID_DESCRIPTOR_0 { FileId: id },
        };
        let handle = unsafe {
            OpenFileById(
                raw(volume),
                &descriptor,
                access,
                FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
                None,
                FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OPEN_REPARSE_POINT,
            )
        }?;
        Ok(unsafe { File::from_raw_handle(handle.0 as _) })
    }

    // Resolves only `name` inside the open `parent`, without following a link.
    fn open_child(parent: &File, name: &OsStr, access: u32) -> Result<File> {
        let mut wide: Vec<u16> = name.encode_wide().collect();
        let length = (wide.len() * 2) as u16;
        let name = UNICODE_STRING {
            Length: length,
            MaximumLength: length,
            Buffer: PWSTR(wide.as_mut_ptr()),
        };
        let attributes = OBJECT_ATTRIBUTES {
            Length: std::mem::size_of::<OBJECT_ATTRIBUTES>() as u32,
            RootDirectory: raw(parent),
            ObjectName: &name,
            ..Default::default()
        };
        let mut handle = HANDLE::default();
        let mut status = IO_STATUS_BLOCK::default();
        let opened = unsafe {
            NtOpenFile(
                &mut handle,
                access,
                &attributes,
                &mut status,
                (FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE).0,
                (FILE_OPEN_REPARSE_POINT
                    | FILE_OPEN_FOR_BACKUP_INTENT
                    | FILE_SYNCHRONOUS_IO_NONALERT)
                    .0,
            )
        };
        // windows-core 0.52 reads a null message buffer when it formats an NTSTATUS error, so it leaves as its Win32 code.
        if opened.is_err() {
            let code = unsafe { RtlNtStatusToDosError(opened) };
            return Err(std::io::Error::from_raw_os_error(code as i32).into());
        }
        Ok(unsafe { File::from_raw_handle(handle.0 as _) })
    }

    fn raw(file: &File) -> HANDLE {
        HANDLE(file.as_raw_handle() as isize)
    }

    fn is_link(file: &File) -> Result<bool> {
        let mut info = FILE_ATTRIBUTE_TAG_INFO::default();
        unsafe {
            GetFileInformationByHandleEx(
                raw(file),
                FileAttributeTagInfo,
                std::ptr::addr_of_mut!(info).cast(),
                std::mem::size_of_val(&info) as u32,
            )
        }?;
        Ok(info.FileAttributes & FILE_ATTRIBUTE_REPARSE_POINT.0 != 0
            && info.ReparseTag & NAME_SURROGATE != 0)
    }

    // An id no longer in use fails with ERROR_INVALID_PARAMETER, so the entry is looked up by its name.
    fn gone(parent: &File, name: &OsStr, id: i64) -> bool {
        match open_child(parent, name, FILE_READ_ATTRIBUTES.0 | SYNCHRONIZE.0) {
            Ok(entry) => file_id(&entry).is_ok_and(|found| found != id),
            Err(e) => not_found(&e),
        }
    }

    fn not_found(e: &anyhow::Error) -> bool {
        e.downcast_ref::<std::io::Error>()
            .is_some_and(|e| e.kind() == ErrorKind::NotFound)
    }

    pub(super) fn file_id(file: &File) -> Result<i64> {
        let mut info = BY_HANDLE_FILE_INFORMATION::default();
        unsafe { GetFileInformationByHandle(raw(file), &mut info) }?;
        Ok(((u64::from(info.nFileIndexHigh) << 32) | u64::from(info.nFileIndexLow)) as i64)
    }

    /// The entry's owner as an SDDL SID, such as `BA`.
    fn owner(file: &File) -> Result<String> {
        // Room for the descriptor header and the longest SID.
        let mut buffer = [0u64; 16];
        let descriptor = PSECURITY_DESCRIPTOR(buffer.as_mut_ptr().cast());
        let mut needed = 0;
        unsafe {
            GetKernelObjectSecurity(
                raw(file),
                OWNER_SECURITY_INFORMATION.0,
                descriptor,
                std::mem::size_of_val(&buffer) as u32,
                &mut needed,
            )
        }?;
        let mut sddl = PWSTR::null();
        unsafe {
            ConvertSecurityDescriptorToStringSecurityDescriptorW(
                descriptor,
                SDDL_REVISION_1,
                OWNER_SECURITY_INFORMATION,
                &mut sddl,
                None,
            )
        }?;
        let owner = unsafe { sddl.to_string() };
        // Nothing actionable on failure.
        let _ = unsafe { LocalFree(HLOCAL(sddl.0.cast())) };
        Ok(owner?.trim_start_matches("O:").to_string())
    }

    // Deletes the entry itself, as the handle was opened without following a link; closing it drops the name.
    fn delete(file: File) -> Result<()> {
        // POSIX semantics drop the name as this handle closes, even while a user still holds the entry open.
        let flags = FILE_DISPOSITION_FLAG_DELETE.0
            | FILE_DISPOSITION_FLAG_POSIX_SEMANTICS.0
            | FILE_DISPOSITION_FLAG_IGNORE_READONLY_ATTRIBUTE.0;
        let ex = FILE_DISPOSITION_INFO_EX {
            Flags: FILE_DISPOSITION_INFO_EX_FLAGS(flags),
        };
        let plain = FILE_DISPOSITION_INFO {
            DeleteFile: BOOLEAN(1),
        };
        unsafe {
            SetFileInformationByHandle(
                raw(&file),
                FileDispositionInfoEx,
                std::ptr::addr_of!(ex).cast(),
                std::mem::size_of_val(&ex) as u32,
            )
        }
        // Windows before 10 1809 and Server 2019 has no FileDispositionInfoEx.
        .or_else(|_| unsafe {
            SetFileInformationByHandle(
                raw(&file),
                FileDispositionInfo,
                std::ptr::addr_of!(plain).cast(),
                std::mem::size_of_val(&plain) as u32,
            )
        })?;
        Ok(())
    }

    // Unlike SetSecurityInfo, this sets the one object and propagates nothing down the tree by path.
    fn set(file: &File, acl: &SecurityDescriptor) -> Result<()> {
        unsafe {
            SetKernelObjectSecurity(
                raw(file),
                OWNER_SECURITY_INFORMATION | DACL_SECURITY_INFORMATION,
                acl.get(),
            )
        }?;
        Ok(())
    }

    /// The entries of a folder, read through its handle: file id, whether it is a folder, name.
    fn list(dir: &File) -> Result<Vec<(i64, bool, OsString)>> {
        let mut entries = vec![];
        let mut buffer = vec![0u64; 8 * 1024];
        loop {
            let read = unsafe {
                GetFileInformationByHandleEx(
                    raw(dir),
                    FileIdBothDirectoryInfo,
                    buffer.as_mut_ptr().cast(),
                    (buffer.len() * 8) as u32,
                )
            };
            match read {
                Err(e) if e.code() == ERROR_NO_MORE_FILES.to_hresult() => return Ok(entries),
                Err(e) => return Err(e).context("cannot list a folder"),
                Ok(()) => {}
            }
            let mut offset = 0;
            loop {
                let info = unsafe { buffer.as_ptr().cast::<u8>().add(offset) }
                    .cast::<FILE_ID_BOTH_DIR_INFO>();
                let (next, attributes, id, name) = unsafe {
                    let name = std::slice::from_raw_parts(
                        std::ptr::addr_of!((*info).FileName).cast::<u16>(),
                        (*info).FileNameLength as usize / 2,
                    );
                    (
                        (*info).NextEntryOffset,
                        (*info).FileAttributes,
                        (*info).FileId,
                        name,
                    )
                };
                if name != [0x2e] && name != [0x2e, 0x2e] {
                    let is_dir = attributes & FILE_ATTRIBUTE_DIRECTORY.0 != 0;
                    entries.push((id, is_dir, OsString::from_wide(name)));
                }
                if next == 0 {
                    break;
                }
                offset += next as usize;
            }
        }
    }

    /// Backup, restore and take-ownership enabled on this thread only, so an ACL that shuts SYSTEM out cannot stop the lock.
    struct Privileges;

    impl Privileges {
        fn enable() -> Result<Self> {
            unsafe { ImpersonateSelf(SecurityImpersonation) }.context("cannot impersonate")?;
            let privileges = Self;
            let mut token = HANDLE::default();
            unsafe {
                OpenThreadToken(
                    GetCurrentThread(),
                    TOKEN_ADJUST_PRIVILEGES,
                    true,
                    &mut token,
                )
            }
            .context("cannot open the thread token")?;
            let token = unsafe { OwnedHandle::from_raw_handle(token.0 as _) };
            for name in [SE_BACKUP_NAME, SE_RESTORE_NAME, SE_TAKE_OWNERSHIP_NAME] {
                let mut state = TOKEN_PRIVILEGES {
                    PrivilegeCount: 1,
                    ..Default::default()
                };
                state.Privileges[0].Attributes = SE_PRIVILEGE_ENABLED;
                unsafe {
                    LookupPrivilegeValueW(PCWSTR::null(), name, &mut state.Privileges[0].Luid)?;
                    AdjustTokenPrivileges(
                        HANDLE(token.as_raw_handle() as isize),
                        false,
                        Some(&state),
                        0,
                        None,
                        None,
                    )?;
                }
            }
            Ok(privileges)
        }
    }

    impl Drop for Privileges {
        fn drop(&mut self) {
            // Nothing actionable on failure: at worst the thread keeps its own token with these privileges on.
            let _ = unsafe { RevertToSelf() };
        }
    }
}

#[cfg(test)]
#[path = "secured_lock_tests.rs"]
mod tests;
