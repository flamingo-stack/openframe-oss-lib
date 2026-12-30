package com.openframe.api.service.mdm;

import com.openframe.api.service.rmm.fleet.FleetMdmClientProvider;
import com.openframe.api.service.mdm.WindowsProfilePayloadValidator.Setting;
import com.openframe.audit.AuditDetail;
import com.openframe.audit.Audited;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.ConflictException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.device.mdm.MdmProfileIncidentRule;
import com.openframe.data.document.device.mdm.WindowsMdmProfile;
import com.openframe.data.document.device.mdm.WindowsMdmProfile.PendingAssignment;
import com.openframe.data.document.device.mdm.WindowsProfileStatus;
import com.openframe.data.repository.device.mdm.WindowsMdmProfileStore;
import com.openframe.data.repository.device.mdm.WindowsProfileDeviceStatusRepository;
import com.openframe.data.repository.device.mdm.WindowsProfileDeviceStatusRepository.StatusRepairCandidate;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.sdk.fleetmdm.FleetMdmClient;
import com.openframe.sdk.fleetmdm.FleetMdmClient.WindowsProfileHostStatus;
import com.openframe.sdk.fleetmdm.exception.FleetMdmApiException;
import com.openframe.security.access.CallerCustomers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.openframe.data.document.audit.AuditAction.WINDOWS_MDM_PROFILE_CREATE;
import static com.openframe.data.document.audit.AuditAction.WINDOWS_MDM_PROFILE_DEFAULTS;
import static com.openframe.data.document.audit.AuditAction.WINDOWS_MDM_PROFILE_DELETE;
import static com.openframe.data.document.audit.AuditAction.WINDOWS_MDM_PROFILE_RETRY;
import static com.openframe.data.document.audit.AuditAction.WINDOWS_MDM_PROFILE_UPDATE;
import static com.openframe.data.document.audit.AuditDetailKey.APPLY_TO_EXISTING;
import static com.openframe.data.document.audit.AuditDetailKey.INCIDENT_RULE;
import static com.openframe.data.document.audit.AuditDetailKey.ORGANIZATION_IDS;
import static com.openframe.data.document.device.mdm.WindowsMdmProfile.State.ACTIVE;
import static com.openframe.data.document.device.mdm.WindowsMdmProfile.State.CREATING;
import static com.openframe.data.document.device.mdm.WindowsMdmProfile.State.DELETING;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.FAILED;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.PENDING;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.VERIFIED;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.VERIFYING;
import static org.apache.commons.lang3.StringUtils.EMPTY;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.REQUEST_TIMEOUT;
import static org.springframework.http.HttpStatus.Series.CLIENT_ERROR;
import static org.springframework.http.HttpStatus.TOO_MANY_REQUESTS;

/** Saves the Windows profiles and customer assignments that technicians manage in OpenFrame. */
@Slf4j
@Service
@RequiredArgsConstructor
public class WindowsMdmProfileService {

    private static final Duration LEASE_DURATION = Duration.ofMinutes(2);
    private static final int MAX_NAME_LENGTH = 255;
    private static final String APPROVAL_SCOPE_CHANGED =
            "The Windows profile customer scope has changed or was not recorded. Request a new approval.";
    private static final List<WindowsProfileStatus> REPAIRABLE_STATUSES = List.of(VERIFYING, VERIFIED, FAILED);
    private final WindowsMdmProfileStore store;
    private final WindowsProfileTargetResolver targets;
    private final FleetMdmClientProvider fleetProvider;
    private final TenantIdProvider tenants;
    private final WindowsProfilePayloadValidator payloadValidator;
    private final WindowsProfileTicketRuleValidator ticketRules;
    private final WindowsMdmProfileReservationMapper mapper;
    private final WindowsProfileDeviceStatusRepository deviceStatuses;

    public List<WindowsMdmProfile> list() {
        return store.active(tenants.getTenantId());
    }

    public List<String> listAssignedOrganizationIds() {
        return store.activeProfileOrganizationIds(tenants.getTenantId());
    }

    public WindowsMdmProfile get(String profileId) {
        return store.active(tenants.getTenantId(), profileId)
                .orElseThrow(() -> new NotFoundException("Windows MDM profile was not found"));
    }

    public MdmProfileIncidentRule defaults() {
        return store.findTenantFailurePolicy(tenants.getTenantId()).orElse(MdmProfileIncidentRule.DEFAULT);
    }

    public List<Setting> preview(Create command) {
        name(command.name());
        List<Setting> settings = payloadValidator.settings(command.payload());
        List<String> organizations = customerSelection(command.organizationIds());
        targets.requireCustomers(tenants.getTenantId(), organizations);
        validateRule(Optional.ofNullable(command.incidentRule()).orElseGet(this::defaults));
        return settings;
    }

    public List<Setting> settings(WindowsMdmProfile profile) {
        return payloadValidator.settings(profile.getPayload());
    }

    public long enrolledDeviceCount(List<String> organizationIds) {
        List<Long> hostIds = targets.hostIds(tenants.getTenantId(), organizationIds);
        if (hostIds.isEmpty()) {
            return 0;
        }
        return fleetProvider.client().countEnrolledWindowsProfileHosts(hostIds);
    }

    public Map<String, Integer> customerEnrolledDeviceCounts(List<String> organizationIds) {
        Map<String, List<Long>> hostsByCustomer = targets.hostIdsByCustomer(tenants.getTenantId(), organizationIds);
        List<Long> candidates = hostsByCustomer.values().stream().flatMap(List::stream).distinct().sorted().toList();
        Set<Long> enrolled = enrolledHostIds(candidates);
        return organizationIds.stream().distinct().collect(Collectors.toMap(Function.identity(), organizationId ->
                Math.toIntExact(hostsByCustomer.getOrDefault(organizationId, List.of()).stream()
                        .filter(enrolled::contains).count())));
    }

    private Set<Long> enrolledHostIds(List<Long> candidates) {
        if (candidates.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(fleetProvider.client().listEnrolledWindowsProfileHostIds(candidates));
    }

    @Audited(action = WINDOWS_MDM_PROFILE_CREATE, targetId = "#result.id", targetName = "#command.name()",
            details = @AuditDetail(key = ORGANIZATION_IDS,
                    value = "#result == null ? #command.organizationIds() : #result.organizationIds"))
    public WindowsMdmProfile create(Create command) {
        List<String> organizations = customerSelection(command.organizationIds());
        String title = name(command.name());
        payloadValidator.validate(command.payload());
        String tenant = tenants.getTenantId();
        List<Long> hosts = targets.requireCustomersAndFindHostIds(tenant, organizations);
        MdmProfileIncidentRule rule = validateRule(Optional.ofNullable(command.incidentRule()).orElseGet(this::defaults));
        WindowsMdmProfile profile = reserve(command, new CreateState(title, organizations, tenant, rule));
        return createInFleet(profile, hosts);
    }

    private WindowsMdmProfile reserve(Create command, CreateState state) {
        Instant now = Instant.now();
        var reservation = WindowsMdmProfile.builder()
                .id("w" + UUID.randomUUID())
                .nameKey(state.name().toLowerCase(Locale.ROOT))
                .createdAt(now)
                .automaticTicketEnabledAt(initialTicketEnablement(state.incidentRule(), now))
                .state(CREATING)
                .leaseOwner(UUID.randomUUID().toString())
                .leaseUntil(now.plus(LEASE_DURATION));
        mapper.copyReservationFields(command, state, reservation);
        WindowsMdmProfile profile = reservation.build();
        try {
            store.reserve(profile);
        } catch (DuplicateKeyException duplicate) {
            throw new ConflictException("A profile with this name already exists");
        }
        return profile;
    }

    private static Instant initialTicketEnablement(MdmProfileIncidentRule rule, Instant createdAt) {
        return rule.createTicket() ? createdAt : null;
    }

    private WindowsMdmProfile createInFleet(WindowsMdmProfile profile, List<Long> hosts) {
        String tenant = profile.getTenantId();
        String id = profile.getId();
        String owner = profile.getLeaseOwner();
        try {
            return completeCreate(profile, hosts);
        } catch (FleetMdmApiException failure) {
            throw handleCreateFailure(profile, failure);
        } finally {
            store.release(tenant, id, owner);
        }
    }

    private WindowsMdmProfile completeCreate(WindowsMdmProfile profile, List<Long> hosts) {
        String id = profile.getId();
        FleetMdmClient.WindowsProfile created = fleetProvider.client().createWindowsProfile(
                id, profile.getName(), profile.getPayload(), hosts);
        if (!id.equals(created.profileUuid())) {
            throw new IllegalStateException("Fleet returned an unexpected profile ID");
        }
        requireLease(store.activate(profile.getTenantId(), id, profile.getLeaseOwner()));
        profile.setState(ACTIVE);
        return profile;
    }

    private RuntimeException handleCreateFailure(WindowsMdmProfile profile, FleetMdmApiException failure) {
        if (definitiveRefusal(failure)) {
            store.discard(profile.getTenantId(), profile.getId(), profile.getLeaseOwner());
        }
        return profileFailure(failure);
    }

    @Audited(action = WINDOWS_MDM_PROFILE_UPDATE, targetId = "#profileId",
            details = {
                    @AuditDetail(key = ORGANIZATION_IDS, value = "#organizationIds", onlyWhenNoResult = true),
                    @AuditDetail(key = INCIDENT_RULE, value = "#incidentRule", onlyWhenNoResult = true)})
    public WindowsMdmProfile update(String profileId, List<String> organizationIds, MdmProfileIncidentRule incidentRule) {
        return update(profileId, organizationIds, incidentRule, null);
    }

    @Audited(action = WINDOWS_MDM_PROFILE_UPDATE, targetId = "#profileId",
            details = @AuditDetail(key = ORGANIZATION_IDS, value = "#organizationIds", onlyWhenNoResult = true))
    public WindowsMdmProfile updateApprovedAssignment(String profileId, List<String> organizationIds,
                                                      List<String> approvedOrganizationIds) {
        requireRecordedApprovalScope(approvedOrganizationIds);
        return update(profileId, organizationIds, null, approvedOrganizationIds);
    }

    private WindowsMdmProfile update(String profileId, List<String> organizationIds, MdmProfileIncidentRule incidentRule,
                                    List<String> approvedOrganizationIds) {
        List<String> organizations = customerSelection(organizationIds);
        String tenant = tenants.getTenantId();
        targets.requireCustomers(tenant, organizations);
        MdmProfileIncidentRule rule = incidentRule == null ? null : validateRule(incidentRule);
        return withActive(profileId, profile -> {
            requireUnchangedApprovalScope(profile, approvedOrganizationIds);
            return update(profile, organizations, rule);
        });
    }

    @Audited(action = WINDOWS_MDM_PROFILE_UPDATE, targetId = "#profileId",
            details = @AuditDetail(key = INCIDENT_RULE, value = "#incidentRule", onlyWhenNoResult = true))
    public WindowsMdmProfile updateIncidentRule(String profileId, MdmProfileIncidentRule incidentRule) {
        MdmProfileIncidentRule rule = validateRule(incidentRule);
        return withActive(profileId, profile -> update(profile, profile.getOrganizationIds(), rule));
    }

    private WindowsMdmProfile update(WindowsMdmProfile profile, List<String> organizations, MdmProfileIncidentRule rule) {
        String tenant = profile.getTenantId();
        String id = profile.getId();
        Instant now = Instant.now();
        if (!profile.getOrganizationIds().equals(organizations)) {
            PendingAssignment pending = new PendingAssignment(organizations, rule, now);
            requireLease(store.stageAssignment(tenant, id, profile.getLeaseOwner(), pending));
            return applyRequestedAssignment(profile, pending);
        }
        requireLease(store.update(tenant, id, profile.getLeaseOwner(), organizations, Optional.ofNullable(rule), now));
        return updatedProfile(profile, organizations, rule);
    }

    private WindowsMdmProfile applyRequestedAssignment(WindowsMdmProfile profile, PendingAssignment pending) {
        try {
            return completeAssignment(profile, pending);
        } catch (FleetMdmApiException failure) {
            throw handleAssignmentFailure(profile, failure);
        }
    }

    private WindowsMdmProfile completeAssignment(WindowsMdmProfile profile, PendingAssignment pending) {
        sendFleetAssignments(profile, pending.organizationIds());
        return store.commitAssignment(profile.getTenantId(), profile.getId(), profile.getLeaseOwner(), pending)
                .orElseThrow(() -> new ConflictException("This profile is being updated"));
    }

    private RuntimeException handleAssignmentFailure(WindowsMdmProfile profile, FleetMdmApiException failure) {
        if (definitiveRefusal(failure)) {
            store.discardAssignment(profile.getTenantId(), profile.getId(), profile.getLeaseOwner());
        }
        return profileFailure(failure);
    }

    private static WindowsMdmProfile updatedProfile(WindowsMdmProfile profile, List<String> organizations,
                                                    MdmProfileIncidentRule rule) {
        profile.setOrganizationIds(organizations);
        if (rule != null) {
            profile.setIncidentRule(rule);
        }
        return profile;
    }

    @Audited(action = WINDOWS_MDM_PROFILE_DELETE, targetId = "#profileId")
    public String delete(String profileId) {
        return delete(profileId, null);
    }

    @Audited(action = WINDOWS_MDM_PROFILE_DELETE, targetId = "#profileId")
    public String deleteApprovedProfile(String profileId, List<String> approvedOrganizationIds) {
        requireRecordedApprovalScope(approvedOrganizationIds);
        return delete(profileId, approvedOrganizationIds);
    }

    private String delete(String profileId, List<String> approvedOrganizationIds) {
        return withActive(profileId, profile -> {
            requireUnchangedApprovalScope(profile, approvedOrganizationIds);
            requireLease(store.startDelete(profile.getTenantId(), profileId, profile.getLeaseOwner()));
            deleteRequestedProfile(profile);
            return profileId;
        });
    }

    private static void requireRecordedApprovalScope(List<String> approvedOrganizationIds) {
        if (approvedOrganizationIds == null || approvedOrganizationIds.isEmpty()) {
            throw new ConflictException(APPROVAL_SCOPE_CHANGED);
        }
    }

    private static void requireUnchangedApprovalScope(WindowsMdmProfile profile, List<String> approvedOrganizationIds) {
        if (approvedOrganizationIds != null
                && !Set.copyOf(approvedOrganizationIds).equals(Set.copyOf(profile.getOrganizationIds()))) {
            throw new ConflictException(APPROVAL_SCOPE_CHANGED);
        }
    }

    private void deleteRequestedProfile(WindowsMdmProfile profile) {
        try {
            deleteInFleet(profile);
        } catch (FleetMdmApiException failure) {
            throw handleRequestedDeleteFailure(profile, failure);
        }
    }

    private RuntimeException handleRequestedDeleteFailure(WindowsMdmProfile profile, FleetMdmApiException failure) {
        if (definitiveRefusal(failure)) {
            store.restore(profile.getTenantId(), profile.getId(), profile.getLeaseOwner());
        }
        return profileFailure(failure);
    }

    private void deleteInFleet(WindowsMdmProfile profile) {
        try {
            fleetProvider.client().deleteWindowsProfile(profile.getId());
        } catch (FleetMdmApiException failure) {
            requireFleetProfileRemoved(failure);
        }
        store.discard(profile.getTenantId(), profile.getId(), profile.getLeaseOwner());
    }

    private static void requireFleetProfileRemoved(FleetMdmApiException failure) {
        if (failure.getStatusCode() != NOT_FOUND.value()) {
            throw failure;
        }
    }

    @Audited(action = WINDOWS_MDM_PROFILE_RETRY, targetId = "#profileId", deviceId = "#machineId", compare = false)
    public String retry(String profileId, String machineId) {
        return withActive(profileId, profile -> {
            long hostId = targets.requireHostId(profile.getTenantId(), machineId, profile.getOrganizationIds());
            try {
                fleetProvider.client().retryWindowsProfile(profileId, hostId);
                return machineId;
            } catch (FleetMdmApiException failure) {
                throw profileFailure(failure);
            }
        });
    }

    @Audited(action = WINDOWS_MDM_PROFILE_DEFAULTS,
            details = {
                    @AuditDetail(key = INCIDENT_RULE, value = "#rule"),
                    @AuditDetail(key = APPLY_TO_EXISTING, value = "#applyToExisting ? true : null")})
    public MdmProfileIncidentRule updateDefaults(MdmProfileIncidentRule rule, boolean applyToExisting) {
        CallerCustomers.requireEveryCustomer();
        validateRule(rule);
        String tenant = tenants.getTenantId();
        store.saveTenantFailurePolicy(tenant, rule);
        if (applyToExisting) {
            store.applyTenantFailurePolicyToActiveProfiles(tenant, rule, Instant.now());
        }
        return rule;
    }

    public ReconciliationResult reconcile() {
        String tenant = tenants.getTenantId();
        List<WindowsMdmProfile> profiles = store.forReconciliation(tenant);
        Map<ReconciliationStatus, List<String>> results = profiles.stream()
                .collect(Collectors.groupingBy(this::reconcileProfile,
                        Collectors.mapping(WindowsMdmProfile::getId, Collectors.toList())));
        return new ReconciliationResult(profiles.size(), results.getOrDefault(ReconciliationStatus.SKIPPED, List.of()).size(),
                List.copyOf(results.getOrDefault(ReconciliationStatus.FAILED, List.of())));
    }

    private ReconciliationStatus reconcileProfile(WindowsMdmProfile stored) {
        try {
            return reconcileWithLease(stored);
        } catch (Exception failure) {
            logReconciliationFailure(stored, failure);
            return ReconciliationStatus.FAILED;
        }
    }

    private ReconciliationStatus reconcileWithLease(WindowsMdmProfile stored) {
        Optional<WindowsMdmProfile> leased = acquire(stored.getTenantId(), stored.getId(), stored.getState());
        if (leased.isEmpty()) {
            return ReconciliationStatus.SKIPPED;
        }
        reconcileLeased(leased.get());
        return ReconciliationStatus.RECONCILED;
    }

    private static void logReconciliationFailure(WindowsMdmProfile profile, Exception failure) {
        if (failure instanceof FleetMdmApiException fleetFailure) {
            log.warn("Windows profile reconciliation deferred for tenantId={}, profileId={}, cause={}, fleetStatus={}",
                    profile.getTenantId(), profile.getId(), failure.getClass().getSimpleName(), fleetFailure.getStatusCode());
            return;
        }
        log.warn("Windows profile reconciliation deferred for tenantId={}, profileId={}, cause={}",
                profile.getTenantId(), profile.getId(), failure.getClass().getSimpleName());
    }

    private void reconcileLeased(WindowsMdmProfile profile) {
        try {
            reconcileState(profile);
        } finally {
            store.release(profile.getTenantId(), profile.getId(), profile.getLeaseOwner());
        }
    }

    private void reconcileState(WindowsMdmProfile profile) {
        switch (profile.getState()) {
            case CREATING -> recoverCreate(profile);
            case ACTIVE -> reconcileActiveAssignment(profile);
            case DELETING -> deleteInFleet(profile);
        }
    }

    private void reconcileActiveAssignment(WindowsMdmProfile profile) {
        PendingAssignment pending = profile.getPendingAssignment();
        if (pending == null) {
            replaceHosts(profile, profile.getOrganizationIds());
        } else {
            completeAssignment(profile, pending);
        }
        reconcilePendingStatuses(profile);
    }

    private void reconcilePendingStatuses(WindowsMdmProfile profile) {
        String tenant = profile.getTenantId();
        String profileId = profile.getId();
        List<StatusRepairCandidate> candidates = deviceStatuses
                .findByTenantIdAndProfileUuidAndRemovedFalseAndStatusIn(tenant, profileId, REPAIRABLE_STATUSES).stream()
                .filter(row -> row.version() != null)
                .toList();
        if (candidates.isEmpty()) {
            return;
        }
        Map<Long, Boolean> pendingByHost = fleetProvider.client().getWindowsProfileStatuses(profileId).stream()
                .collect(Collectors.toMap(WindowsProfileHostStatus::hostId,
                        host -> PENDING.name().equalsIgnoreCase(host.status()), Boolean::logicalAnd));
        candidates.stream()
                .filter(row -> Boolean.TRUE.equals(pendingByHost.get(row.fleetHostId())))
                .forEach(row -> deviceStatuses.updateStatusAndClearDetailIfUnchanged(row.id(), tenant, profileId,
                        row.version(), PENDING));
    }

    private void recoverCreate(WindowsMdmProfile profile) {
        findReservedProfile(profile).ifPresentOrElse(remote -> verifyReservedProfileContents(profile, remote),
                () -> recreateReservedProfile(profile));
        replaceHosts(profile, profile.getOrganizationIds());
        requireLease(store.activate(profile.getTenantId(), profile.getId(), profile.getLeaseOwner()));
    }

    private Optional<FleetMdmClient.WindowsProfile> findReservedProfile(WindowsMdmProfile profile) {
        try {
            return Optional.of(fleetProvider.client().getWindowsProfile(profile.getId()));
        } catch (FleetMdmApiException failure) {
            return missingReservedProfile(failure);
        }
    }

    private static Optional<FleetMdmClient.WindowsProfile> missingReservedProfile(FleetMdmApiException failure) {
        if (failure.getStatusCode() != NOT_FOUND.value()) {
            throw failure;
        }
        return Optional.empty();
    }

    private void recreateReservedProfile(WindowsMdmProfile profile) {
        List<Long> hosts = targets.hostIds(profile.getTenantId(), profile.getOrganizationIds());
        try {
            var created = fleetProvider.client().createWindowsProfile(profile.getId(), profile.getName(), profile.getPayload(), hosts);
            verifyReservedProfileIdentity(profile, created);
        } catch (FleetMdmApiException failure) {
            recoverCreateConflict(profile, failure);
        }
    }

    private void recoverCreateConflict(WindowsMdmProfile profile, FleetMdmApiException failure) {
        if (failure.getStatusCode() != CONFLICT.value()) {
            throw failure;
        }
        verifyReservedProfileContents(profile, findReservedProfile(profile).orElseThrow(() -> failure));
    }

    private static void verifyReservedProfileContents(WindowsMdmProfile expected, FleetMdmClient.WindowsProfile remote) {
        verifyReservedProfileIdentity(expected, remote);
        if (!expected.getPayload().equals(remote.syncml())) {
            throw new IllegalStateException("Fleet profile settings differ from the reserved profile");
        }
    }

    private static void verifyReservedProfileIdentity(WindowsMdmProfile expected, FleetMdmClient.WindowsProfile remote) {
        if (!expected.getId().equals(remote.profileUuid()) || !expected.getName().equals(remote.name())) {
            throw new IllegalStateException("Fleet profile identity differs from the reserved profile");
        }
    }

    private void replaceHosts(WindowsMdmProfile profile, List<String> organizations) {
        try {
            sendFleetAssignments(profile, organizations);
        } catch (FleetMdmApiException failure) {
            throw profileFailure(failure);
        }
    }

    private void sendFleetAssignments(WindowsMdmProfile profile, List<String> organizations) {
        List<Long> hosts = targets.hostIds(profile.getTenantId(), organizations);
        fleetProvider.client().replaceWindowsProfileHosts(profile.getId(), hosts, profile.getAssignmentGeneration());
    }

    private <T> T withActive(String profileId, Function<WindowsMdmProfile, T> operation) {
        String tenant = tenants.getTenantId();
        WindowsMdmProfile profile = acquire(tenant, profileId, ACTIVE)
                .orElseThrow(() -> unavailableActiveProfile(tenant, profileId));
        try {
            requireLease(profile.getPendingAssignment() == null);
            return operation.apply(profile);
        } finally {
            store.release(tenant, profileId, profile.getLeaseOwner());
        }
    }

    private RuntimeException unavailableActiveProfile(String tenant, String profileId) {
        if (store.active(tenant, profileId).isPresent()) {
            return new ConflictException("This profile is being updated");
        }
        return new NotFoundException("Windows MDM profile was not found");
    }

    private Optional<WindowsMdmProfile> acquire(String tenant, String id, WindowsMdmProfile.State state) {
        Instant now = Instant.now();
        return store.acquire(tenant, id, state, UUID.randomUUID().toString(), now, now.plus(LEASE_DURATION));
    }

    private static void requireLease(boolean updated) {
        if (!updated) {
            throw new ConflictException("This profile is being updated");
        }
    }

    private static String name(String value) {
        String title = value == null ? EMPTY : value.strip();
        boolean invalid = title.isEmpty() || title.codePointCount(0, title.length()) > MAX_NAME_LENGTH;
        if (invalid) {
            throw new BadRequestException("Enter a profile name of up to " + MAX_NAME_LENGTH + " characters");
        }
        return title;
    }

    private static List<String> customerSelection(List<String> values) {
        if (values == null || values.isEmpty() || values.stream().anyMatch(value -> value == null || value.isBlank())) {
            throw new BadRequestException("Pick at least one customer");
        }
        return values.stream().distinct().sorted().toList();
    }

    private MdmProfileIncidentRule validateRule(MdmProfileIncidentRule rule) {
        if (rule == null || rule.severity() == null) {
            throw new BadRequestException("Choose a profile incident severity");
        }
        if (rule.createTicket() && !rule.createIncident()) {
            throw new BadRequestException("Enable incidents before automatic tickets");
        }
        ticketRules.validate(tenants.getTenantId(), rule);
        return rule;
    }

    private static boolean definitiveRefusal(FleetMdmApiException failure) {
        int status = failure.getStatusCode();
        return HttpStatus.Series.resolve(status) == CLIENT_ERROR
                && status != REQUEST_TIMEOUT.value() && status != TOO_MANY_REQUESTS.value();
    }

    private static RuntimeException profileFailure(FleetMdmApiException failure) {
        String reason = failure.getReason();
        String message = reason == null || reason.isBlank() ? "Fleet declined the Windows profile operation" : reason;
        return switch (HttpStatus.resolve(failure.getStatusCode())) {
            case BAD_REQUEST, UNPROCESSABLE_CONTENT -> new BadRequestException(message);
            case NOT_FOUND -> new NotFoundException("Fleet Windows profile or device was not found");
            case CONFLICT -> new ConflictException(message);
            case null, default -> failure;
        };
    }

    /** A technician's request to create a profile for selected customers. */
    public record Create(String name, String payload, List<String> organizationIds,
                         MdmProfileIncidentRule incidentRule, String actorId) {
    }

    /** Summarizes one assignment pass, including failures and profiles already in use. */
    public record ReconciliationResult(int examined, int skipped, List<String> failedProfileIds) {
    }

    private enum ReconciliationStatus {
        RECONCILED,
        SKIPPED,
        FAILED
    }

    /** The checked name, settings and customers used to reserve a profile. */
    record CreateState(String name, List<String> organizationIds,
                       String tenantId, MdmProfileIncidentRule incidentRule) {
    }
}
