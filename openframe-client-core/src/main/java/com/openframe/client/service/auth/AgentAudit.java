package com.openframe.client.service.auth;

import com.openframe.audit.ActionOutcome;
import com.openframe.audit.AuditCall;
import com.openframe.audit.AuditContext;
import com.openframe.audit.AuditOutcomeResolver;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.audit.targets.ScheduleRemovals;
import com.openframe.client.dto.agent.AgentRegistrationRequest;
import com.openframe.client.dto.agent.AgentRegistrationResponse;
import com.openframe.client.service.installer.InstallerTicketService.IssuedTicket;
import com.openframe.client.service.validator.RegistrationCredential;
import com.openframe.core.agentkey.AgentKeyResponse;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.audit.AuditChange;
import com.openframe.data.document.audit.AuditOutcome;
import com.openframe.data.document.audit.AuditVia;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.tag.Tag;
import com.openframe.data.document.tag.TagEntityType;
import com.openframe.data.model.audit.AuditActor;
import com.openframe.data.model.audit.AuditEntry;
import com.openframe.data.service.rmm.DeletedMachineCleanup.LifecycleChange;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.Strings;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Supplier;

import static com.openframe.data.document.audit.AuditAction.AGENT_LOG_KEY_VIEW;
import static com.openframe.data.document.audit.AuditAction.DEVICE_AUTH_FAIL;
import static com.openframe.data.document.audit.AuditAction.DEVICE_CLIENT_SECRET_REPLACE;
import static com.openframe.data.document.audit.AuditAction.DEVICE_ORGANIZATION_CHANGE;
import static com.openframe.data.document.audit.AuditAction.DEVICE_REGISTER;
import static com.openframe.data.document.audit.AuditAction.DEVICE_REINSTALL;
import static com.openframe.data.document.audit.AuditAction.DEVICE_UNINSTALL;
import static com.openframe.data.document.audit.AuditAction.REGISTRATION_TICKET_ISSUE;
import static com.openframe.data.document.audit.AuditAction.TAG_CREATE;
import static com.openframe.data.document.audit.AuditAction.TAG_UPDATE;
import static com.openframe.data.document.audit.AuditActorType.DEVICE;
import static com.openframe.data.document.audit.AuditDetailKey.CLAIMED_HOSTNAME;
import static com.openframe.data.document.audit.AuditDetailKey.CLAIMED_ORGANIZATION_ID;
import static com.openframe.data.document.audit.AuditDetailKey.CLAIMED_USER_ID;
import static com.openframe.data.document.audit.AuditDetailKey.ENTITY_TYPE;
import static com.openframe.data.document.audit.AuditDetailKey.GRANT_TYPE;
import static com.openframe.data.document.audit.AuditDetailKey.KEY;
import static com.openframe.data.document.audit.AuditDetailKey.ORGANIZATION_ID;
import static com.openframe.data.document.audit.AuditDetailKey.PLATFORM;
import static com.openframe.data.document.audit.AuditDetailKey.REGISTRATION_TICKET_ID;
import static com.openframe.data.document.audit.AuditDetailKey.TAGS;
import static com.openframe.data.document.audit.AuditDetailKey.VALUES;
import static com.openframe.data.document.audit.AuditDetailKey.VIA;
import static org.apache.commons.lang3.StringUtils.isNotBlank;

@Component
@RequiredArgsConstructor
public class AgentAudit {

    private static final String AGENT_CLIENT_PREFIX = "agent_";

    private final AuditRecorder auditRecorder;
    private final AuditOutcomeResolver outcomeResolver;
    private final AuditedMethodRunner auditedMethodRunner;

    public static final class Registration {

        private final Map<String, Object> details = new HashMap<>();

        public void organizationResolved(String claimed, String resolved) {
            if (!claimed.equals(resolved)) {
                details.put(CLAIMED_ORGANIZATION_ID.getKey(), claimed);
            }
        }

        public void tagsAssigned(List<String> tags) {
            if (!tags.isEmpty()) {
                details.put(TAGS.getKey(), tags);
            }
        }
    }

    public IssuedTicket issueRegistrationTicket(String platform, String clientIp, Supplier<IssuedTicket> issue) {
        AuditCall auditCall = AuditCall.of(REGISTRATION_TICKET_ISSUE, null, Map.of())
                .withTargetIdOf(issued -> ((IssuedTicket) issued).installCode().getId())
                .withDetailsOf(issued -> issued instanceof IssuedTicket ticket
                        ? Map.of(REGISTRATION_TICKET_ID.getKey(), ticket.ticketId(), PLATFORM.getKey(), platform)
                        : Map.of(PLATFORM.getKey(), platform))
                .withRepeatKey(clientIp)
                .withActorOf(_ -> AuditActor.system());
        return auditedMethodRunner.run(auditCall, issue::get);
    }

    public AgentRegistrationResponse register(String machineId, RegistrationCredential credential,
                                              AgentRegistrationRequest request,
                                              Function<Registration, AgentRegistrationResponse> register) {
        Registration registration = registrationOf(credential, request);
        return auditedMethodRunner.run(DEVICE_REGISTER, machineId, registration.details,
                () -> register.apply(registration));
    }

    private static Registration registrationOf(RegistrationCredential credential, AgentRegistrationRequest request) {
        Registration registration = new Registration();
        registration.details.putAll(credential.auditDetails());
        if (isNotBlank(request.getUserId())) {
            registration.details.put(CLAIMED_USER_ID.getKey(), request.getUserId());
        }
        return registration;
    }

    public AgentRegistrationResponse reinstall(String machineId, List<String> roles, RegistrationCredential credential,
                                               AgentRegistrationRequest request,
                                               Function<Registration, AgentRegistrationResponse> reinstall) {
        AuditContext device = auditRecorder.context(AuditActor.fromAgent(machineId, roles, null));
        Registration registration = registrationOf(credential, request);
        AuditCall auditCall = AuditCall.of(DEVICE_REINSTALL, machineId, registration.details)
                .withStoreIfUnchanged(_ -> true);
        return auditRecorder.runInContext(device, () -> auditedMethodRunner.run(auditCall,
                () -> reinstall.apply(registration)));
    }

    public void replaceClientSecret(String machineId, Runnable replace) {
        AuditCall auditCall = AuditCall.of(DEVICE_CLIENT_SECRET_REPLACE, machineId).withStoreIfUnchanged(_ -> true);
        auditedMethodRunner.runWithoutResult(auditCall, replace);
    }

    public void recordRegistrationRefused(AuditAction action, String machineId, String reason,
                                          AgentRegistrationRequest request) {
        AuditVia via = machineId == null ? AuditVia.REGISTER : AuditVia.REINSTALL;
        Map<String, Object> details = new HashMap<>();
        details.put(VIA.getKey(), via.getValue());
        details.put(CLAIMED_HOSTNAME.getKey(), request.getHostname());
        details.put(CLAIMED_ORGANIZATION_ID.getKey(), request.getOrganizationId());
        String deviceKey = Objects.requireNonNullElse(machineId,
                request.getOrganizationId() + ":" + request.getHostname());
        auditRecorder.recordOnce(AuditEntry.builder()
                .action(action)
                .outcome(AuditOutcome.REFUSED)
                .reason(reason)
                .targetId(machineId)
                .details(details)
                .build(), via.getValue() + ":" + deviceKey);
    }

    public void recordOrganizationChange(Machine machine, String previousOrganizationId) {
        String organizationId = machine.getOrganizationId();
        auditRecorder.record(AuditEntry.builder()
                .action(DEVICE_ORGANIZATION_CHANGE)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(machine.getMachineId())
                .targetName(machine.deviceName())
                .organizationId(organizationId)
                .deviceId(machine.getMachineId())
                .changes(Map.of(ORGANIZATION_ID.getKey(), new AuditChange(previousOrganizationId, organizationId)))
                .build());
    }

    public void recordTagValuesAdded(Tag tag, List<String> valuesBefore) {
        auditRecorder.record(tagEventOf(TAG_UPDATE, tag)
                .details(Map.of(ENTITY_TYPE.getKey(), TagEntityType.DEVICE))
                .changes(Map.of(VALUES.getKey(), new AuditChange(valuesBefore, tag.getValues())))
                .build());
    }

    private static AuditEntry.AuditEntryBuilder tagEventOf(AuditAction action, Tag tag) {
        return AuditEntry.builder()
                .action(action)
                .outcome(AuditOutcome.SUCCESS)
                .targetId(tag.getId())
                .targetName(tag.getKey());
    }

    public void recordTagCreated(Tag saved, String key) {
        Map<String, Object> details = new HashMap<>();
        details.put(ENTITY_TYPE.getKey(), TagEntityType.DEVICE);
        details.put(KEY.getKey(), key);
        details.put(VALUES.getKey(), saved.getValues());
        auditRecorder.record(tagEventOf(TAG_CREATE, saved).details(details).build());
    }

    public void recordSecretRefused(String machineId, AuditVia via, RuntimeException failure) {
        auditRecorder.recordOnce(AuditEntry.builder()
                .action(DEVICE_AUTH_FAIL)
                .targetId(machineId)
                .details(Map.of(VIA.getKey(), via.getValue())), failure, via.getValue() + ":" + machineId);
    }

    public void recordTokenFailure(String clientId, String grantType, RuntimeException failure) {
        ActionOutcome outcome = failure instanceof BadJwtException
                ? new ActionOutcome(AuditOutcome.REFUSED, failure.getMessage())
                : outcomeResolver.ofFailure(failure);
        String machineId = Strings.CS.removeStart(clientId, AGENT_CLIENT_PREFIX);
        auditRecorder.recordOnce(AuditEntry.builder()
                .action(DEVICE_AUTH_FAIL)
                .outcome(outcome.outcome())
                .reason(outcome.reason())
                .targetId(machineId)
                .details(Map.of(VIA.getKey(), AuditVia.TOKEN.getValue(), GRANT_TYPE.getKey(), grantType))
                .build(), grantType + ":" + Objects.requireNonNullElse(clientId, "-"));
    }

    private record FetchedLogKey(AgentKeyResponse key, boolean firstFetch) {
    }

    public AgentKeyResponse viewLogKey(Supplier<AgentKeyResponse> current,
                                       BiPredicate<String, AgentKeyResponse> markFetched) {
        String machineId = machineIdOf(auditRecorder.context().actor());
        AuditCall auditCall = AuditCall.of(AGENT_LOG_KEY_VIEW, null)
                .withDeviceIdOf(_ -> machineId)
                .withStoreIf(fetched -> ((FetchedLogKey) fetched).firstFetch());
        return auditedMethodRunner.run(auditCall, () -> fetchKey(machineId, current, markFetched)).key();
    }

    private static String machineIdOf(AuditActor actor) {
        return actor.type() == DEVICE ? actor.id() : null;
    }

    private FetchedLogKey fetchKey(String machineId, Supplier<AgentKeyResponse> current,
                                   BiPredicate<String, AgentKeyResponse> markFetched) {
        AgentKeyResponse key = current.get();
        if (machineId == null || !auditedMethodRunner.isEnabled()) {
            return new FetchedLogKey(key, true);
        }
        return new FetchedLogKey(key, markFetched.test(machineId, key));
    }

    public void uninstall(String machineId, List<String> roles, String tenantId, Runnable uninstall) {
        AuditActor agent = AuditActor.fromAgent(machineId, roles, tenantId);
        AuditContext device = auditRecorder.context(agent);
        auditRecorder.runInContext(device, () -> auditedMethodRunner.run(DEVICE_UNINSTALL, machineId, uninstall));
    }

    public void recordScheduleRemovals(LifecycleChange change) {
        auditRecorder.recordAll(ScheduleRemovals.of(change));
    }
}
