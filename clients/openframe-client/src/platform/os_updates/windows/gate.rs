use std::collections::BTreeSet;

use super::model::{
    auto_update_off, ours_au, stock_server_au, stock_server_au_off, Manageability,
    NotManageableReason, Reading, RegValue, RegValues, SystemFacts, WindowsInventory,
    DOMAIN_CONTROLLER, SERVER, WINDOWS_11_FIRST_BUILD, WORKSTATION,
};

const GENERAL_EDITIONS: [&str; 13] = [
    "Professional",
    "ProfessionalN",
    "ProfessionalWorkstation",
    "ProfessionalWorkstationN",
    "ProfessionalEducation",
    "ProfessionalEducationN",
    "Enterprise",
    "EnterpriseN",
    "EnterpriseEval",
    "Education",
    "EducationN",
    "IoTEnterprise",
    MULTI_SESSION_EDITION,
];
const MULTI_SESSION_EDITION: &str = "ServerRdsh";
const LTSC_EDITIONS: [&str; 3] = ["EnterpriseS", "EnterpriseSN", "IoTEnterpriseS"];
const AZURE_SERVER_EDITIONS: [&str; 2] = ["ServerAzureEdition", "ServerTurbine"];
const WINDOWS_10_22H2_BUILD: u32 = 19045;
const LTSC_BUILDS: [u32; 2] = [17763, 19044];
const SERVER_BUILDS: [u32; 3] = [14393, 17763, 20348];
const WINDOWS_24H2_BUILD: u32 = 26100;
const ENGINE_SERVICES: [&str; 2] = ["wuauserv", "TrustedInstaller"];
const DISABLED_START: u32 = 4;
const PRE_BOOT_INPUT_PROTECTORS: [u32; 4] = [4, 5, 6, 8];
const TPM_PROTECTOR: u32 = 1;
const EXTERNAL_KEY_PROTECTOR: u32 = 2;

#[derive(Clone, Copy)]
enum Channel {
    General,
    Ltsc,
    Server,
}

pub fn manageability(inventory: &WindowsInventory) -> Manageability {
    use NotManageableReason::*;

    let mut reasons = BTreeSet::new();
    let management = &inventory.management;

    let system = known(&inventory.system, &mut reasons);
    let server = matches!(system.and_then(channel), Some(Channel::Server));
    if let Some(system) = system {
        match channel(system) {
            None => {
                reasons.insert(UnsupportedEdition);
            }
            Some(channel) => match system.current_build.parse::<u32>() {
                Err(_) => {
                    reasons.insert(Unreadable);
                }
                Ok(build) if !build_supported(channel, build) => {
                    reasons.insert(UnsupportedVersion);
                }
                Ok(_) => {}
            },
        }
    }

    if let Some(Some(filter)) = known(&inventory.write_filter, &mut reasons) {
        if filter.current_enabled || filter.next_enabled {
            reasons.insert(WriteFilter);
        }
    }

    let wu_policy = known(&management.wu_policy, &mut reasons).and_then(Option::as_ref);
    let wu_au_policy = known(&management.wu_au_policy, &mut reasons).and_then(Option::as_ref);
    let turned_off = wu_au_policy
        .is_some_and(|values| auto_update_off(values) || server && stock_server_au_off(values));
    // In a domain a live group policy may be what turned them off.
    let left_off = turned_off && known(&management.domain_joined, &mut reasons) != Some(&true);
    let wu_au_policy = wu_au_policy
        .filter(|values| !(left_off || ours_au(values) || server && stock_server_au(values)));
    if matches!(
        wu_au_policy.and_then(|values| values.get("UseWUServer")),
        Some(RegValue::Number(1))
    ) {
        reasons.insert(Wsus);
    }
    if let Some(services) = known(&management.update_services, &mut reasons) {
        if services.iter().any(|service| service.is_managed) {
            reasons.insert(Wsus);
        }
    }
    if [wu_policy, wu_au_policy]
        .into_iter()
        .flatten()
        .flatten()
        .any(|(name, value)| !(name == "AUOptions" && matches!(value, RegValue::Number(0))))
    {
        reasons.insert(GroupPolicy);
    }

    if let Some(Some(values)) = known(&management.mdm_update_policies, &mut reasons) {
        if !windows_own_mdm_policies(values) {
            reasons.insert(Mdm);
        }
    }

    if known(&management.config_mgr_client, &mut reasons) == Some(&true) {
        reasons.insert(ConfigMgr);
    }

    if let Some(starts) = known(&management.service_start_types, &mut reasons) {
        let disabled = ENGINE_SERVICES.iter().any(
            |name| !matches!(starts.get(*name), Some(Some(start)) if *start != DISABLED_START),
        );
        if disabled {
            reasons.insert(UpdateServiceDisabled);
        }
    }

    if let Some(Some(bitlocker)) = known(&inventory.bitlocker, &mut reasons) {
        let kinds = &bitlocker.protector_types;
        if kinds
            .iter()
            .any(|kind| PRE_BOOT_INPUT_PROTECTORS.contains(kind))
            || kinds.contains(&EXTERNAL_KEY_PROTECTOR) && !kinds.contains(&TPM_PROTECTOR)
        {
            reasons.insert(BitLockerPreBootInput);
        }
    }

    if reasons.is_empty() {
        Manageability::Manageable
    } else {
        Manageability::NotManageable {
            reasons: reasons.into_iter().collect(),
        }
    }
}

fn known<'a, T>(
    reading: &'a Reading<T>,
    reasons: &mut BTreeSet<NotManageableReason>,
) -> Option<&'a T> {
    if reading.is_err() {
        reasons.insert(NotManageableReason::Unreadable);
    }
    reading.as_ref().ok()
}

/// Windows' own provider of MDM update policies, there without an MDM too.
const WINDOWS_OWN_MDM_PROVIDER: &str = "B04F44A4-B696-4B56-934A-C11667E944E4";
/// It only allows updates that need no restart: 1 also on a device in an Intune that does not
/// manage its updates.
const REBOOTLESS_UPDATES: &str = "AllowRebootlessUpdates";
/// What else it writes: 0 while no cloud update service manages the device.
const WINDOWS_OWN_MDM_POLICIES: [&str; 4] = [
    "DriverUpdateEnrolled",
    "FeatureUpdateEnrolled",
    "QualityUpdateEnrolled",
    "QuickMachineRecoveryEnrolled",
];

/// The MDM update policies are only those Windows writes itself, none of which says that a service
/// manages the updates, and what stays of a policy an MDM removed: a value nobody provides.
fn windows_own_mdm_policies(values: &RegValues) -> bool {
    values.keys().all(|name| {
        let policy = name
            .strip_suffix("_ProviderSet")
            .or_else(|| name.strip_suffix("_WinningProvider"))
            .unwrap_or(name);
        let holds = |name: &str, data: u64| matches!(values.get(name), Some(RegValue::Number(number)) if *number == data);
        let manages_nothing = if policy == REBOOTLESS_UPDATES {
            holds(policy, 0) || holds(policy, 1)
        } else {
            WINDOWS_OWN_MDM_POLICIES.contains(&policy) && holds(policy, 0)
        };
        let provider_set = format!("{policy}_ProviderSet");
        let winning_provider = format!("{policy}_WinningProvider");
        let removed = !values.contains_key(&provider_set) && !values.contains_key(&winning_provider);
        removed
            || manages_nothing
                && holds(&provider_set, 1)
                && matches!(
                    values.get(&winning_provider),
                    Some(RegValue::Text(provider)) if provider.eq_ignore_ascii_case(WINDOWS_OWN_MDM_PROVIDER)
                )
    })
}

fn channel(system: &SystemFacts) -> Option<Channel> {
    let edition = system.edition_id.as_str();
    match system.product_type.as_str() {
        WORKSTATION if GENERAL_EDITIONS.contains(&edition) => Some(Channel::General),
        WORKSTATION if LTSC_EDITIONS.contains(&edition) => Some(Channel::Ltsc),
        SERVER if edition == MULTI_SESSION_EDITION => Some(Channel::General),
        SERVER | DOMAIN_CONTROLLER
            if edition.starts_with("Server") && !AZURE_SERVER_EDITIONS.contains(&edition) =>
        {
            Some(Channel::Server)
        }
        _ => None,
    }
}

fn build_supported(channel: Channel, build: u32) -> bool {
    match channel {
        Channel::General => build == WINDOWS_10_22H2_BUILD || build >= WINDOWS_11_FIRST_BUILD,
        Channel::Ltsc => LTSC_BUILDS.contains(&build) || build >= WINDOWS_24H2_BUILD,
        Channel::Server => SERVER_BUILDS.contains(&build) || build >= WINDOWS_24H2_BUILD,
    }
}

#[cfg(test)]
#[path = "gate_tests.rs"]
mod tests;
