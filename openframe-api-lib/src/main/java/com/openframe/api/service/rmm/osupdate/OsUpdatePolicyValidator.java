package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyInput;
import com.openframe.api.exception.OsUpdatePolicyConflictException;
import com.openframe.api.service.mdm.WindowsProfileTicketRuleValidator;
import com.openframe.core.exception.ValidationException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallWindow;
import com.openframe.data.document.rmm.osupdate.OsProductType;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import com.openframe.data.repository.organization.OrganizationRepository;
import com.openframe.data.service.TenantIdProvider;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
@RequiredArgsConstructor
public class OsUpdatePolicyValidator {

    private static final int NAMED_DEVICES_LIMIT = 10;
    // The limits of the software update form (PackageUpdateSettingsInput): the agent shows one restart dialog.
    private static final long MAX_RESTART_DEADLINE_SECONDS = 2_592_000;
    private static final int MIN_RESTART_COUNTDOWN_SECONDS = 60;
    private static final int MAX_RESTART_COUNTDOWN_SECONDS = 1_800;
    private static final int MAX_DAYS_AFTER_RELEASE = 365;
    private static final Pattern TIME_OF_DAY = Pattern.compile("([01]\\d|2[0-3]):[0-5]\\d");
    private static final String INCIDENT_SETTINGS = "incidentSettings";
    private static final String INCIDENT_DEFAULTS = "incidentDefaults";
    private static final String INSTALL_WINDOW_DAYS_OF_WEEK = "installWindow.daysOfWeek";
    private static final String INSTALL_WINDOW_TO_TIME = "installWindow.toTime";
    private static final String NOT_TIME_OF_DAY = "must be a time as HH:mm";
    private static final String DAYS_AFTER_RELEASE_OUT_OF_RANGE = "must be from 0 up to " + MAX_DAYS_AFTER_RELEASE;
    private static final String POLICY_NOT_VALID = "OS update policy is not valid: ";
    private static final String SETTINGS_NOT_VALID = "OS update settings are not valid: ";

    private final OsUpdatePolicyDeviceChecker osUpdatePolicyDeviceChecker;
    private final WindowsProfileTicketRuleValidator windowsProfileTicketRuleValidator;
    private final TenantIdProvider tenantIdProvider;
    private final OrganizationRepository organizationRepository;

    public void validate(OsUpdatePolicyValidationContext osUpdatePolicyValidationContext) {
        OsUpdatePolicyInput osUpdatePolicyInput = osUpdatePolicyValidationContext.getOsUpdatePolicyInput();
        Collection<OsUpdatePolicy> otherOsUpdatePolicies = osUpdatePolicyValidationContext.getOtherOsUpdatePolicies();
        List<ValidationException.FieldError> fieldErrors = new ArrayList<>();
        validateName(osUpdatePolicyInput, fieldErrors);
        validateRestart(osUpdatePolicyInput, fieldErrors);
        validateInstallWindow(osUpdatePolicyInput, fieldErrors);
        validateDaysAfterRelease(osUpdatePolicyInput, fieldErrors);
        validateIncidentSettings(INCIDENT_SETTINGS, osUpdatePolicyInput.getIncidentSettings(), fieldErrors);
        validateMachineIds(osUpdatePolicyValidationContext, fieldErrors);
        validateOrganizationIds(osUpdatePolicyInput, fieldErrors);
        throwIfNotValid(fieldErrors);
        validateTicket(osUpdatePolicyInput.getIncidentSettings());
        verifyNoPolicyOfTheSameDevices(osUpdatePolicyInput, otherOsUpdatePolicies);
        verifyAddedDevices(osUpdatePolicyValidationContext);
    }

    // The incident settings of the tenant's new policies: refused like those of a policy.
    public void validateIncidentDefaults(OsUpdateIncidentSettings incidentDefaults) {
        List<ValidationException.FieldError> fieldErrors = new ArrayList<>();
        validateIncidentSettings(INCIDENT_DEFAULTS, incidentDefaults, fieldErrors);
        throwIfNotValid(SETTINGS_NOT_VALID, fieldErrors);
        validateTicket(incidentDefaults);
    }

    public void verifyAddedDevices(OsUpdatePolicyValidationContext osUpdatePolicyValidationContext) {
        Collection<OsUpdatePolicy> otherOsUpdatePolicies = osUpdatePolicyValidationContext.getOtherOsUpdatePolicies();
        Collection<String> addedMachineIds = osUpdatePolicyValidationContext.getAddedMachineIds();
        Collection<Machine> addedMachines = osUpdatePolicyValidationContext.getAddedMachines();
        Collection<DeviceOsState> addedDeviceOsStates = osUpdatePolicyValidationContext.getAddedDeviceOsStates();
        if (osUpdatePolicyValidationContext.isMoveDevices()) {
            List<String> movableMachineIds = osUpdatePolicyDeviceChecker.selectAssignableOrMovableMachineIdsAmong(
                    addedMachineIds, addedMachines, addedDeviceOsStates);
            validateAddedDevices(addedMachineIds, movableMachineIds);
            return;
        }
        verifyNoDeviceOfAnotherPolicy(addedDeviceOsStates, otherOsUpdatePolicies);
        List<String> assignableMachineIds = osUpdatePolicyDeviceChecker.selectAssignableMachineIdsAmong(
                addedMachineIds, addedMachines, addedDeviceOsStates);
        validateAddedDevices(addedMachineIds, assignableMachineIds);
    }

    // A policy is refused when a device would be named by it and by another policy: nobody could say which of
    // the two applies.
    public void verifyNoDeviceOfAnotherPolicy(Collection<DeviceOsState> deviceOsStates,
                                              Collection<OsUpdatePolicy> otherOsUpdatePolicies) {
        otherOsUpdatePolicies.stream()
                .map(other -> findConflict(deviceOsStates, other))
                .flatMap(Optional::stream)
                .findFirst()
                .ifPresent(conflict -> {
                    throw new OsUpdatePolicyConflictException(conflict);
                });
    }

    // A policy is refused when it and another policy take the devices of one organization and product type:
    // nobody could say which of the two a new device joins. A policy of every organization and a policy of
    // chosen organizations go together: the device joins the policy of its organization.
    private void verifyNoPolicyOfTheSameDevices(OsUpdatePolicyInput osUpdatePolicyInput,
                                                Collection<OsUpdatePolicy> otherOsUpdatePolicies) {
        OsProductType osProductType = osUpdatePolicyInput.getOsProductType();
        if (osProductType == null) {
            return;
        }
        List<String> organizationIds = organizationIdsOf(osUpdatePolicyInput.getOrganizationIds());
        otherOsUpdatePolicies.stream()
                .filter(other -> other.getOsProductType() == osProductType)
                .filter(other -> takesSameOrganization(organizationIds, organizationIdsOf(other.getOrganizationIds())))
                .findFirst()
                .ifPresent(other -> {
                    throw new OsUpdatePolicyConflictException(
                            "The policy '%s' already takes the devices of the same organization and type"
                                    .formatted(other.getName()));
                });
    }

    private boolean takesSameOrganization(List<String> organizationIds, List<String> otherOrganizationIds) {
        boolean bothOfEveryOrganization = organizationIds.isEmpty() && otherOrganizationIds.isEmpty();
        boolean shared = organizationIds.stream().anyMatch(otherOrganizationIds::contains);
        return bothOfEveryOrganization || shared;
    }

    private List<String> organizationIdsOf(List<String> organizationIds) {
        return organizationIds == null ? List.of() : organizationIds;
    }

    private void validateAddedDevices(Collection<String> addedMachineIds, List<String> assignableMachineIds) {
        List<String> refusedMachineIds = addedMachineIds.stream()
                .filter(machineId -> !assignableMachineIds.contains(machineId))
                .toList();
        if (refusedMachineIds.isEmpty()) {
            return;
        }
        String message = "names devices a policy cannot take: " + describeIds(refusedMachineIds);
        ValidationException.FieldError fieldError = new ValidationException.FieldError("machineIds", message);
        throwIfNotValid(List.of(fieldError));
    }

    // A device to remove that the policy does not name is refused: removing it would change nothing, and the
    // caller most likely named the wrong device.
    public void verifyDevicesToRemove(Collection<String> removeMachineIds, Collection<String> storedMachineIds) {
        Set<String> namedMachineIds = new HashSet<>(storedMachineIds);
        List<String> unnamedMachineIds = removeMachineIds.stream()
                .filter(machineId -> !namedMachineIds.contains(machineId))
                .toList();
        if (unnamedMachineIds.isEmpty()) {
            return;
        }
        String message = "names devices the policy does not name: " + describeIds(unnamedMachineIds);
        ValidationException.FieldError fieldError = new ValidationException.FieldError("removeMachineIds", message);
        throwIfNotValid(List.of(fieldError));
    }

    private void throwIfNotValid(List<ValidationException.FieldError> fieldErrors) {
        throwIfNotValid(POLICY_NOT_VALID, fieldErrors);
    }

    // GraphQL answers with the message alone, so the message lists what is wrong.
    private void throwIfNotValid(String notValid, List<ValidationException.FieldError> fieldErrors) {
        if (fieldErrors.isEmpty()) {
            return;
        }
        String reasons = fieldErrors.stream()
                .map(fieldError -> fieldError.field() + " " + fieldError.message())
                .collect(Collectors.joining("; "));
        throw new ValidationException(notValid + reasons, fieldErrors);
    }

    // An organization the tenant does not have would make the policy take no device of it, silently.
    private void validateOrganizationIds(OsUpdatePolicyInput osUpdatePolicyInput,
                                         List<ValidationException.FieldError> fieldErrors) {
        List<String> organizationIds = organizationIdsOf(osUpdatePolicyInput.getOrganizationIds());
        if (organizationIds.isEmpty()) {
            return;
        }
        Set<String> foundOrganizationIds = organizationRepository
                .findByOrganizationIdIn(new LinkedHashSet<>(organizationIds)).stream()
                .map(Organization::getOrganizationId)
                .collect(Collectors.toSet());
        List<String> unknownOrganizationIds = organizationIds.stream()
                .filter(organizationId -> !foundOrganizationIds.contains(organizationId))
                .toList();
        if (!unknownOrganizationIds.isEmpty()) {
            fieldErrors.add(new ValidationException.FieldError("organizationIds",
                    "names unknown organizations: " + describeIds(unknownOrganizationIds)));
        }
    }

    private void validateName(OsUpdatePolicyInput osUpdatePolicyInput,
                              List<ValidationException.FieldError> fieldErrors) {
        if (StringUtils.isBlank(osUpdatePolicyInput.getName())) {
            fieldErrors.add(new ValidationException.FieldError("name", "must not be blank"));
        }
    }

    // No deadline = the device restarts when its user does: the countdown is not read then.
    private void validateRestart(OsUpdatePolicyInput osUpdatePolicyInput,
                                 List<ValidationException.FieldError> fieldErrors) {
        Long restartDeadlineSeconds = osUpdatePolicyInput.getRestartDeadlineSeconds();
        if (restartDeadlineSeconds == null) {
            return;
        }
        if (restartDeadlineSeconds <= 0 || restartDeadlineSeconds > MAX_RESTART_DEADLINE_SECONDS) {
            fieldErrors.add(new ValidationException.FieldError(
                    "restartDeadlineSeconds", "must be from 1 up to 2592000 (30 days)"));
        }
        Integer restartCountdownSeconds = osUpdatePolicyInput.getRestartCountdownSeconds();
        if (restartCountdownSeconds == null) {
            fieldErrors.add(new ValidationException.FieldError(
                    "restartCountdownSeconds", "must be set when restartDeadlineSeconds is set"));
        } else if (restartCountdownSeconds < MIN_RESTART_COUNTDOWN_SECONDS
                || restartCountdownSeconds > MAX_RESTART_COUNTDOWN_SECONDS) {
            fieldErrors.add(new ValidationException.FieldError(
                    "restartCountdownSeconds", "must be from 60 (1 minute) up to 1800 (30 minutes)"));
        }
    }

    private void validateInstallWindow(OsUpdatePolicyInput osUpdatePolicyInput,
                                       List<ValidationException.FieldError> fieldErrors) {
        OsUpdateInstallWindow osUpdateInstallWindow = osUpdatePolicyInput.getInstallWindow();
        if (osUpdateInstallWindow == null) {
            return;
        }
        List<DayOfWeek> daysOfWeek = osUpdateInstallWindow.getDaysOfWeek();
        String fromTime = osUpdateInstallWindow.getFromTime();
        String toTime = osUpdateInstallWindow.getToTime();
        if (CollectionUtils.isEmpty(daysOfWeek)) {
            fieldErrors.add(new ValidationException.FieldError(INSTALL_WINDOW_DAYS_OF_WEEK, "must not be empty"));
        } else if (hasRepeatedDay(daysOfWeek)) {
            fieldErrors.add(new ValidationException.FieldError(
                    INSTALL_WINDOW_DAYS_OF_WEEK, "must not list a day twice"));
        }
        if (isNotTimeOfDay(fromTime)) {
            fieldErrors.add(new ValidationException.FieldError("installWindow.fromTime", NOT_TIME_OF_DAY));
        }
        if (isNotTimeOfDay(toTime)) {
            fieldErrors.add(new ValidationException.FieldError(INSTALL_WINDOW_TO_TIME, NOT_TIME_OF_DAY));
        } else if (toTime.equals(fromTime)) {
            fieldErrors.add(new ValidationException.FieldError(INSTALL_WINDOW_TO_TIME, "must differ from fromTime"));
        }
    }

    private boolean hasRepeatedDay(List<DayOfWeek> daysOfWeek) {
        long distinctDayCount = daysOfWeek.stream().distinct().count();
        return distinctDayCount < daysOfWeek.size();
    }

    private boolean isNotTimeOfDay(String time) {
        return time == null || !TIME_OF_DAY.matcher(time).matches();
    }

    private void validateDaysAfterRelease(OsUpdatePolicyInput osUpdatePolicyInput,
                                          List<ValidationException.FieldError> fieldErrors) {
        int daysAfterRelease = osUpdatePolicyInput.getDaysAfterRelease();
        boolean negative = daysAfterRelease < 0;
        boolean aboveMax = daysAfterRelease > MAX_DAYS_AFTER_RELEASE;
        if (negative || aboveMax) {
            fieldErrors.add(new ValidationException.FieldError("daysAfterRelease", DAYS_AFTER_RELEASE_OUT_OF_RANGE));
        }
    }

    private void validateIncidentSettings(String field, OsUpdateIncidentSettings osUpdateIncidentSettings,
                                          List<ValidationException.FieldError> fieldErrors) {
        if (osUpdateIncidentSettings == null) {
            return;
        }
        boolean createIncident = osUpdateIncidentSettings.isCreateIncident();
        if (createIncident && osUpdateIncidentSettings.getSeverity() == null) {
            fieldErrors.add(new ValidationException.FieldError(
                    field + ".severity", "must be set when createIncident is true"));
        }
        if (osUpdateIncidentSettings.isCreateTicket() && !createIncident) {
            fieldErrors.add(new ValidationException.FieldError(
                    field + ".createTicket", "must be false when createIncident is false"));
        }
    }

    private void validateTicket(OsUpdateIncidentSettings osUpdateIncidentSettings) {
        if (osUpdateIncidentSettings == null) {
            return;
        }
        String tenantId = tenantIdProvider.getTenantId();
        windowsProfileTicketRuleValidator.validate(tenantId, osUpdateIncidentSettings.getTicketStatusId(),
                osUpdateIncidentSettings.getTicketAssigneeId());
    }

    // A policy may name no device; only Add All Devices that matches none is refused.
    private void validateMachineIds(OsUpdatePolicyValidationContext osUpdatePolicyValidationContext,
                                    List<ValidationException.FieldError> fieldErrors) {
        if (!osUpdatePolicyValidationContext.isAllAssignableDevicesAsked()
                || namesAnyDevice(osUpdatePolicyValidationContext)) {
            return;
        }
        fieldErrors.add(new ValidationException.FieldError("allAssignableDevices",
                "matches no device and machineIds is empty: the policy would name no device"));
    }

    private boolean namesAnyDevice(OsUpdatePolicyValidationContext osUpdatePolicyValidationContext) {
        OsUpdatePolicyInput osUpdatePolicyInput = osUpdatePolicyValidationContext.getOsUpdatePolicyInput();
        List<String> machineIds = osUpdatePolicyInput.getMachineIds();
        Collection<String> allAssignableMachineIds = osUpdatePolicyValidationContext.getAllAssignableMachineIds();
        return !CollectionUtils.isEmpty(machineIds) || !allAssignableMachineIds.isEmpty();
    }

    private Optional<String> findConflict(Collection<DeviceOsState> deviceOsStates, OsUpdatePolicy other) {
        String otherId = other.getId();
        List<String> sharedMachineIds = deviceOsStates.stream()
                .filter(deviceOsState -> otherId.equals(deviceOsState.getOsUpdatePolicyId()))
                .map(DeviceOsState::getMachineId)
                .toList();
        return sharedMachineIds.isEmpty()
                ? Optional.empty()
                : Optional.of("The policy '%s' already names the devices %s"
                        .formatted(other.getName(), describeIds(sharedMachineIds)));
    }

    private String describeIds(List<String> ids) {
        String namedIds = ids.stream().limit(NAMED_DEVICES_LIMIT).collect(Collectors.joining(", "));
        int notNamedCount = ids.size() - NAMED_DEVICES_LIMIT;
        return notNamedCount > 0 ? "%s and %d more".formatted(namedIds, notNamedCount) : namedIds;
    }
}
