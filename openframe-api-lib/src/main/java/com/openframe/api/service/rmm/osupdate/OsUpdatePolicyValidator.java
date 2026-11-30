package com.openframe.api.service.rmm.osupdate;

import com.openframe.api.dto.rmm.osupdate.OsUpdatePolicyCommand;
import com.openframe.api.exception.OsUpdatePolicyConflictException;
import com.openframe.core.exception.ValidationException;
import com.openframe.data.document.rmm.osupdate.OsUpdatePolicy;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Component
@ConditionalOnProperty(name = "openframe.rmm.os-update.enabled", havingValue = "true")
public class OsUpdatePolicyValidator {

    private static final int NAMED_DEVICES_LIMIT = 10;

    // A policy is refused when a device would be named by it and by another policy: nobody could say which of
    // the two applies.
    public void validate(OsUpdatePolicyCommand osUpdatePolicyCommand,
                         Collection<OsUpdatePolicy> otherOsUpdatePolicies) {
        List<ValidationException.FieldError> fieldErrors = new ArrayList<>();
        validateName(osUpdatePolicyCommand, fieldErrors);
        validateMachineIds(osUpdatePolicyCommand, fieldErrors);
        if (!fieldErrors.isEmpty()) {
            throw new ValidationException("OS update policy is not valid", fieldErrors);
        }
        otherOsUpdatePolicies.stream()
                .map(other -> findConflict(osUpdatePolicyCommand.getMachineIds(), other))
                .flatMap(Optional::stream)
                .findFirst()
                .ifPresent(conflict -> {
                    throw new OsUpdatePolicyConflictException(conflict);
                });
    }

    private void validateName(OsUpdatePolicyCommand osUpdatePolicyCommand,
                              List<ValidationException.FieldError> fieldErrors) {
        if (StringUtils.isBlank(osUpdatePolicyCommand.getName())) {
            fieldErrors.add(new ValidationException.FieldError("name", "must not be blank"));
        }
    }

    private void validateMachineIds(OsUpdatePolicyCommand osUpdatePolicyCommand,
                                    List<ValidationException.FieldError> fieldErrors) {
        if (CollectionUtils.isEmpty(osUpdatePolicyCommand.getMachineIds())) {
            fieldErrors.add(new ValidationException.FieldError("machineIds", "must not be empty"));
        }
    }

    private Optional<String> findConflict(List<String> machineIds, OsUpdatePolicy other) {
        List<String> sharedMachineIds = machineIds.stream()
                .filter(other.getMachineIds()::contains)
                .toList();
        return sharedMachineIds.isEmpty()
                ? Optional.empty()
                : Optional.of("The policy '%s' already names the devices %s"
                        .formatted(other.getName(), describeDevices(sharedMachineIds)));
    }

    private String describeDevices(List<String> machineIds) {
        String namedMachineIds = machineIds.stream().limit(NAMED_DEVICES_LIMIT).collect(Collectors.joining(", "));
        int notNamedCount = machineIds.size() - NAMED_DEVICES_LIMIT;
        return notNamedCount > 0 ? "%s and %d more".formatted(namedMachineIds, notNamedCount) : namedMachineIds;
    }
}
