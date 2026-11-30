package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyDeviceCheckResult;
import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyInput;
import com.openframe.api.exception.OsUpdatePolicyConflictException;
import com.openframe.core.exception.ValidationException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import com.openframe.data.document.rmm.osupdate.OsUpdateIncidentSettings;
import com.openframe.data.document.rmm.osupdate.OsUpdateInstallWindow;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

    private final OsUpdatePolicyDeviceChecker osUpdatePolicyDeviceChecker;

    // addedMachineIds = the devices the stored policy does not name yet; addedMachines and addedDeviceOsStates =
    // what the tenant stores for them.
    public void validate(OsUpdatePolicyInput osUpdatePolicyInput,
                         Collection<OsUpdatePolicy> otherOsUpdatePolicies,
                         Collection<String> addedMachineIds,
                         Collection<Machine> addedMachines,
                         Collection<DeviceOsState> addedDeviceOsStates) {
        List<ValidationException.FieldError> fieldErrors = new ArrayList<>();
        validateName(osUpdatePolicyInput, fieldErrors);
        validateRestart(osUpdatePolicyInput, fieldErrors);
        validateInstallWindow(osUpdatePolicyInput.getInstallWindow(), fieldErrors);
        validateDaysAfterRelease(osUpdatePolicyInput, fieldErrors);
        validateIncidentSettings(osUpdatePolicyInput.getIncidentSettings(), fieldErrors);
        validateMachineIds(osUpdatePolicyInput, fieldErrors);
        throwIfNotValid(fieldErrors);
        validateAddedDevices(addedMachineIds, addedMachines, addedDeviceOsStates, otherOsUpdatePolicies);
    }

    // A policy is refused when a device would be named by it and by another policy: nobody could say which of
    // the two applies.
    public void verifyNoDeviceOfAnotherPolicy(List<String> machineIds,
                                              Collection<OsUpdatePolicy> otherOsUpdatePolicies) {
        otherOsUpdatePolicies.stream()
                .map(other -> findConflict(machineIds, other))
                .flatMap(Optional::stream)
                .findFirst()
                .ifPresent(conflict -> {
                    throw new OsUpdatePolicyConflictException(conflict);
                });
    }

    private void validateAddedDevices(Collection<String> addedMachineIds, Collection<Machine> addedMachines,
                                      Collection<DeviceOsState> addedDeviceOsStates,
                                      Collection<OsUpdatePolicy> otherOsUpdatePolicies) {
        Map<String, OsUpdatePolicyDeviceCheckResult> resultByMachineId = osUpdatePolicyDeviceChecker.checkDevices(
                addedMachineIds, addedMachines, addedDeviceOsStates, otherOsUpdatePolicies);
        List<String> machineIdsInAnotherPolicy =
                machineIdsWith(OsUpdatePolicyDeviceCheckResult.IN_ANOTHER_POLICY, resultByMachineId);
        verifyNoDeviceOfAnotherPolicy(machineIdsInAnotherPolicy, otherOsUpdatePolicies);
        List<String> unknownMachineIds = machineIdsWith(OsUpdatePolicyDeviceCheckResult.UNKNOWN, resultByMachineId);
        List<String> notReportedMachineIds =
                machineIdsWith(OsUpdatePolicyDeviceCheckResult.NO_OS_REPORT, resultByMachineId);
        List<String> notWindowsMachineIds =
                machineIdsWith(OsUpdatePolicyDeviceCheckResult.NOT_WINDOWS, resultByMachineId);
        List<String> notManageableMachineIds =
                machineIdsWith(OsUpdatePolicyDeviceCheckResult.NOT_MANAGEABLE, resultByMachineId);
        List<ValidationException.FieldError> fieldErrors = new ArrayList<>();
        addDevicesError(fieldErrors, "names unknown devices: ", unknownMachineIds);
        addDevicesError(fieldErrors, "names devices that sent no OS report yet: ", notReportedMachineIds);
        addDevicesError(fieldErrors, "names devices that are not Windows: ", notWindowsMachineIds);
        addDevicesError(fieldErrors, "names devices that are not manageable: ", notManageableMachineIds);
        throwIfNotValid(fieldErrors);
    }

    private List<String> machineIdsWith(OsUpdatePolicyDeviceCheckResult osUpdatePolicyDeviceCheckResult,
                                        Map<String, OsUpdatePolicyDeviceCheckResult> resultByMachineId) {
        return resultByMachineId.entrySet().stream()
                .filter(entry -> entry.getValue() == osUpdatePolicyDeviceCheckResult)
                .map(Map.Entry::getKey)
                .toList();
    }

    private void addDevicesError(List<ValidationException.FieldError> fieldErrors, String reason,
                                 List<String> machineIds) {
        if (!machineIds.isEmpty()) {
            fieldErrors.add(new ValidationException.FieldError("machineIds", reason + describeDevices(machineIds)));
        }
    }

    // GraphQL answers with the message alone, so the message lists what is wrong.
    private void throwIfNotValid(List<ValidationException.FieldError> fieldErrors) {
        if (fieldErrors.isEmpty()) {
            return;
        }
        String reasons = fieldErrors.stream()
                .map(fieldError -> fieldError.field() + " " + fieldError.message())
                .collect(Collectors.joining("; "));
        throw new ValidationException("OS update policy is not valid: " + reasons, fieldErrors);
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

    private void validateInstallWindow(OsUpdateInstallWindow osUpdateInstallWindow,
                                       List<ValidationException.FieldError> fieldErrors) {
        if (osUpdateInstallWindow == null) {
            return;
        }
        if (CollectionUtils.isEmpty(osUpdateInstallWindow.getDaysOfWeek())) {
            fieldErrors.add(new ValidationException.FieldError("installWindow.daysOfWeek", "must not be empty"));
        } else if (hasRepeatedDay(osUpdateInstallWindow)) {
            fieldErrors.add(new ValidationException.FieldError(
                    "installWindow.daysOfWeek", "must not list a day twice"));
        }
        if (isNotTimeOfDay(osUpdateInstallWindow.getFromTime())) {
            fieldErrors.add(new ValidationException.FieldError("installWindow.fromTime", "must be a time as HH:mm"));
        }
        if (isNotTimeOfDay(osUpdateInstallWindow.getToTime())) {
            fieldErrors.add(new ValidationException.FieldError("installWindow.toTime", "must be a time as HH:mm"));
        } else if (osUpdateInstallWindow.getToTime().equals(osUpdateInstallWindow.getFromTime())) {
            fieldErrors.add(new ValidationException.FieldError("installWindow.toTime", "must differ from fromTime"));
        }
    }

    private boolean hasRepeatedDay(OsUpdateInstallWindow osUpdateInstallWindow) {
        List<DayOfWeek> daysOfWeek = osUpdateInstallWindow.getDaysOfWeek();
        return daysOfWeek.stream().distinct().count() < daysOfWeek.size();
    }

    private boolean isNotTimeOfDay(String time) {
        return time == null || !TIME_OF_DAY.matcher(time).matches();
    }

    private void validateDaysAfterRelease(OsUpdatePolicyInput osUpdatePolicyInput,
                                          List<ValidationException.FieldError> fieldErrors) {
        int daysAfterRelease = osUpdatePolicyInput.getDaysAfterRelease();
        if (daysAfterRelease < 0 || daysAfterRelease > MAX_DAYS_AFTER_RELEASE) {
            fieldErrors.add(new ValidationException.FieldError("daysAfterRelease", "must be from 0 up to 365"));
        }
    }

    private void validateIncidentSettings(OsUpdateIncidentSettings osUpdateIncidentSettings,
                                          List<ValidationException.FieldError> fieldErrors) {
        if (osUpdateIncidentSettings == null) {
            return;
        }
        boolean createIncident = osUpdateIncidentSettings.isCreateIncident();
        if (createIncident && osUpdateIncidentSettings.getSeverity() == null) {
            fieldErrors.add(new ValidationException.FieldError(
                    "incidentSettings.severity", "must be set when createIncident is true"));
        }
        if (osUpdateIncidentSettings.isCreateTicket() && !createIncident) {
            fieldErrors.add(new ValidationException.FieldError(
                    "incidentSettings.createTicket", "must be false when createIncident is false"));
        }
    }

    private void validateMachineIds(OsUpdatePolicyInput osUpdatePolicyInput,
                                    List<ValidationException.FieldError> fieldErrors) {
        if (CollectionUtils.isEmpty(osUpdatePolicyInput.getMachineIds())) {
            fieldErrors.add(new ValidationException.FieldError("machineIds", "must not be empty"));
        }
    }

    private Optional<String> findConflict(List<String> machineIds, OsUpdatePolicy other) {
        List<String> otherMachineIds = machineIdsOf(other);
        List<String> sharedMachineIds = machineIds.stream()
                .filter(otherMachineIds::contains)
                .toList();
        return sharedMachineIds.isEmpty()
                ? Optional.empty()
                : Optional.of("The policy '%s' already names the devices %s"
                        .formatted(other.getName(), describeDevices(sharedMachineIds)));
    }

    // A policy stored before the device list moved to the top level has no list.
    private List<String> machineIdsOf(OsUpdatePolicy osUpdatePolicy) {
        return osUpdatePolicy.getMachineIds() == null ? List.of() : osUpdatePolicy.getMachineIds();
    }

    private String describeDevices(List<String> machineIds) {
        String namedMachineIds = machineIds.stream().limit(NAMED_DEVICES_LIMIT).collect(Collectors.joining(", "));
        int notNamedCount = machineIds.size() - NAMED_DEVICES_LIMIT;
        return notNamedCount > 0 ? "%s and %d more".formatted(namedMachineIds, notNamedCount) : namedMachineIds;
    }
}
