use std::path::Path;

use anyhow::{bail, Context, Result};
use core_foundation::url::CFURL;
use security_framework::os::macos::code_signing::{Flags, SecRequirement, SecStaticCode};

use crate::platform::DirectoryManager;

// Developer ID markers too: the team OU alone also matches the team's Apple Development certificates.
pub(crate) const FLAMINGO_DEVELOPER_ID: &str = r#"anchor apple generic and certificate 1[field.1.2.840.113635.100.6.2.6] and certificate leaf[field.1.2.840.113635.100.6.1.13] and certificate leaf[subject.OU] = "F7LDSU8JPJ""#;

pub fn verify(path: &Path, identifier: Option<&str>) -> Result<()> {
    let code = DirectoryManager::find_app_bundle_path(path).unwrap_or_else(|| path.to_path_buf());
    let requirement = match identifier {
        None => FLAMINGO_DEVELOPER_ID.to_string(),
        Some(id) if is_plain_identifier(id) => {
            format!(r#"identifier "{id}" and {FLAMINGO_DEVELOPER_ID}"#)
        }
        Some(id) => bail!("the signing identifier {id:?} is not a plain bundle identifier"),
    };
    check(&code, &requirement)
}

fn is_plain_identifier(id: &str) -> bool {
    !id.is_empty()
        && id
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_'))
}

fn check(code: &Path, requirement: &str) -> Result<()> {
    let requirement: SecRequirement = requirement
        .parse()
        .context("the signature requirement is not valid")?;
    let url = CFURL::from_path(code, code.is_dir())
        .with_context(|| format!("{} is not a file URL", code.display()))?;
    SecStaticCode::from_path(&url, Flags::NONE)
        .with_context(|| format!("cannot read the code signature of {}", code.display()))?
        .check_validity(
            Flags::CHECK_ALL_ARCHITECTURES | Flags::CHECK_NESTED_CODE | Flags::STRICT_VALIDATE,
            &requirement,
        )
        .with_context(|| {
            format!(
                "{} is not signed with the Flamingo Developer ID",
                code.display()
            )
        })
}

#[cfg(test)]
#[path = "macos_tests.rs"]
mod tests;
