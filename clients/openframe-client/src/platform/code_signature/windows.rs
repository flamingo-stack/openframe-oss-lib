use std::os::windows::ffi::OsStrExt;
use std::path::Path;

use anyhow::{anyhow, bail, ensure, Result};
use tracing::warn;
use windows::core::{GUID, PCWSTR};
use windows::Win32::Foundation::{
    CERT_E_REVOCATION_FAILURE, CRYPT_E_REVOCATION_OFFLINE, HANDLE, HWND,
};
use windows::Win32::Security::Cryptography::{
    szOID_ORGANIZATION_NAME, CertGetEnhancedKeyUsage, CertGetNameStringW, CERT_CONTEXT,
    CERT_NAME_ATTR_TYPE, CTL_USAGE,
};
use windows::Win32::Security::WinTrust::{
    WTHelperGetProvCertFromChain, WTHelperGetProvSignerFromChain, WTHelperProvDataFromStateData,
    WinVerifyTrust, WINTRUST_ACTION_GENERIC_VERIFY_V2, WINTRUST_DATA, WINTRUST_DATA_0,
    WINTRUST_DATA_REVOCATION_CHECKS, WINTRUST_FILE_INFO, WTD_CHOICE_FILE, WTD_REVOKE_NONE,
    WTD_REVOKE_WHOLECHAIN, WTD_STATEACTION_CLOSE, WTD_STATEACTION_VERIFY, WTD_UI_NONE,
};

const FLAMINGO_ORGANIZATION: &str = "Flamingo AI, Inc.";
// The EKU Azure Trusted Signing puts on the certificates of this signing profile; they live 3 days, so no thumbprint.
const FLAMINGO_SIGNING_EKU: &str = "1.3.6.1.4.1.311.97.69987927.201857781.97069573.164642049";

pub fn verify(path: &Path) -> Result<()> {
    let status = match trusted(path, WTD_REVOKE_WHOLECHAIN) {
        Ok(signer) => return signer,
        Err(status) => status,
    };
    // Windows soft-fails an unreachable revocation server the same way; a revoked certificate stays refused.
    if status != CERT_E_REVOCATION_FAILURE.0 && status != CRYPT_E_REVOCATION_OFFLINE.0 {
        return Err(untrusted(path, status));
    }
    warn!(
        "Could not check the revocation of the signature of {} (offline?), checking it without",
        path.display()
    );
    match trusted(path, WTD_REVOKE_NONE) {
        Ok(signer) => signer,
        Err(status) => Err(untrusted(path, status)),
    }
}

fn untrusted(path: &Path, status: i32) -> anyhow::Error {
    anyhow!(
        "{} has no trusted Authenticode signature (WinVerifyTrust 0x{:08X})",
        path.display(),
        status as u32
    )
}

/// `Err` carries the WinVerifyTrust status; `Ok` the result of the signer check on a trusted signature.
fn trusted(path: &Path, revocation: WINTRUST_DATA_REVOCATION_CHECKS) -> Result<Result<()>, i32> {
    let wide: Vec<u16> = path.as_os_str().encode_wide().chain(Some(0)).collect();
    let mut file = WINTRUST_FILE_INFO {
        cbStruct: std::mem::size_of::<WINTRUST_FILE_INFO>() as u32,
        pcwszFilePath: PCWSTR(wide.as_ptr()),
        ..Default::default()
    };
    let mut data = WINTRUST_DATA {
        cbStruct: std::mem::size_of::<WINTRUST_DATA>() as u32,
        dwUIChoice: WTD_UI_NONE,
        fdwRevocationChecks: revocation,
        dwUnionChoice: WTD_CHOICE_FILE,
        Anonymous: WINTRUST_DATA_0 { pFile: &mut file },
        dwStateAction: WTD_STATEACTION_VERIFY,
        ..Default::default()
    };
    let mut action: GUID = WINTRUST_ACTION_GENERIC_VERIFY_V2;
    let status = unsafe {
        WinVerifyTrust(
            HWND::default(),
            &mut action,
            (&mut data as *mut WINTRUST_DATA).cast(),
        )
    };
    let checked = if status == 0 {
        Ok(check_signer(data.hWVTStateData))
    } else {
        Err(status)
    };
    data.dwStateAction = WTD_STATEACTION_CLOSE;
    unsafe {
        WinVerifyTrust(
            HWND::default(),
            &mut action,
            (&mut data as *mut WINTRUST_DATA).cast(),
        );
    }
    checked
}

fn check_signer(state: HANDLE) -> Result<()> {
    let cert = unsafe {
        let provider = WTHelperProvDataFromStateData(state);
        ensure!(!provider.is_null(), "the signature has no provider data");
        let signer = WTHelperGetProvSignerFromChain(provider, 0, false, 0);
        ensure!(!signer.is_null(), "the signature has no signer");
        let leaf = WTHelperGetProvCertFromChain(signer, 0);
        ensure!(
            !leaf.is_null() && !(*leaf).pCert.is_null(),
            "the signature has no signer certificate"
        );
        (*leaf).pCert
    };
    let organization = organization_of(cert);
    if organization != FLAMINGO_ORGANIZATION {
        bail!("it is signed by {organization:?}, not {FLAMINGO_ORGANIZATION:?}");
    }
    ensure!(
        usages_of(cert)?
            .iter()
            .any(|eku| eku == FLAMINGO_SIGNING_EKU),
        "its signer certificate lacks the Flamingo signing EKU {FLAMINGO_SIGNING_EKU}"
    );
    Ok(())
}

fn organization_of(cert: *const CERT_CONTEXT) -> String {
    let oid = Some(szOID_ORGANIZATION_NAME.0 as *const core::ffi::c_void);
    let len = unsafe { CertGetNameStringW(cert, CERT_NAME_ATTR_TYPE, 0, oid, None) };
    let mut name = vec![0u16; len as usize];
    let written = unsafe { CertGetNameStringW(cert, CERT_NAME_ATTR_TYPE, 0, oid, Some(&mut name)) };
    String::from_utf16_lossy(&name[..(written as usize).saturating_sub(1)])
}

fn usages_of(cert: *const CERT_CONTEXT) -> Result<Vec<String>> {
    let mut size = 0u32;
    unsafe { CertGetEnhancedKeyUsage(cert, 0, None, &mut size) }?;
    let mut buffer = vec![0u64; (size as usize).div_ceil(8)];
    let usage = buffer.as_mut_ptr().cast::<CTL_USAGE>();
    unsafe { CertGetEnhancedKeyUsage(cert, 0, Some(usage), &mut size) }?;
    let usage = unsafe { &*usage };
    let identifiers = if usage.rgpszUsageIdentifier.is_null() {
        &[][..]
    } else {
        unsafe {
            std::slice::from_raw_parts(usage.rgpszUsageIdentifier, usage.cUsageIdentifier as usize)
        }
    };
    Ok(identifiers
        .iter()
        .filter_map(|oid| unsafe { oid.to_string() }.ok())
        .collect())
}

#[cfg(test)]
#[path = "windows_tests.rs"]
mod tests;
