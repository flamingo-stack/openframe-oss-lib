package com.openframe.api.service.mdm;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.openframe.api.dto.shared.CursorPage;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.mdm.MdmProfileIncidentRule;
import com.openframe.data.document.device.mdm.WindowsMdmProfile;
import com.openframe.data.document.device.mdm.WindowsProfileStatus;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.repository.device.MachineRepository;
import com.openframe.data.repository.device.mdm.WindowsProfileStatusReadRepository.CountedProfile;
import com.openframe.data.repository.device.mdm.WindowsProfileStatusReadRepository.ProfilePage;
import com.openframe.data.repository.device.mdm.WindowsProfileStatusReadRepository.ProfilePageQuery;
import com.openframe.data.repository.device.mdm.WindowsProfileStatusReadRepository;
import com.openframe.data.repository.device.mdm.WindowsProfileStatusReadRepository.Row;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.data.service.mdm.DiskEncryptionStates;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.openframe.data.document.device.mdm.WindowsProfileStatus.FAILED;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.PENDING;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.VERIFIED;
import static com.openframe.data.document.device.mdm.WindowsProfileStatus.VERIFYING;
import static org.apache.commons.lang3.StringUtils.stripToEmpty;
import static org.springframework.util.CollectionUtils.isEmpty;
import static org.springframework.util.StringUtils.hasText;

/** Shows technicians the current results of each profile, with failed PCs first. */
@Service
@Slf4j
@RequiredArgsConstructor
public class WindowsMdmProfileReader {

    public static final String SELECTED_ORGANIZATIONS = "SELECTED_ORGANIZATIONS";
    static final String DISK_ENCRYPTION_PROFILE = "Disk encryption";

    private static final String FAILED_CURSOR_PREFIX = "0:";
    private static final String OTHER_CURSOR_PREFIX = "1:";
    private static final List<WindowsProfileStatus> OTHER_STATUSES = List.of(VERIFIED, VERIFYING, PENDING);
    private static final int CURSOR_PREFIX_LENGTH = 2;
    private static final Map<DiskEncryptionState, WindowsProfileStatus> DISK_ENCRYPTION_PROFILE_STATUS = Map.of(
            DiskEncryptionState.ENCRYPTED, VERIFIED,
            DiskEncryptionState.VERIFYING, VERIFYING,
            DiskEncryptionState.ENCRYPTING, PENDING,
            DiskEncryptionState.PENDING, PENDING,
            DiskEncryptionState.FAILED, FAILED);

    private final WindowsMdmProfileService profiles;
    private final WindowsProfileStatusReadRepository statuses;
    private final MachineRepository machines;
    private final TenantIdProvider tenants;
    private final WindowsMdmProfileViewMapper mapper;

    public Profile view(WindowsMdmProfile profile) {
        return views(List.of(profile)).getFirst();
    }

    public List<Profile> views(List<WindowsMdmProfile> source) {
        if (source.isEmpty()) {
            return List.of();
        }
        String tenant = tenants.getTenantId();
        List<WindowsMdmProfile> visible = source.stream().filter(profile -> tenant.equals(profile.getTenantId())).toList();
        if (visible.isEmpty()) {
            log.debug("No profile in list belongs to tenantId={}", tenant);
            return List.of();
        }
        Map<String, Map<WindowsProfileStatus, Integer>> counts = statuses.counts(
                tenant, visible.stream().map(WindowsMdmProfile::getId).toList());
        return visible.stream().map(profile -> mapper.toProfile(profile, counts.getOrDefault(profile.getId(), Map.of()))).toList();
    }

    public ProfileResults readProfilePage(String search, List<String> organizationIds, List<WindowsProfileStatus> filter,
                                          CursorPaginationCriteria pagination) {
        CursorPaginationCriteria normalized = pagination.normalize();
        ProfilePage result = statuses.pageProfiles(tenants.getTenantId(), new ProfilePageQuery(stripToEmpty(search).toLowerCase(Locale.ROOT),
                organizationIds, filter, normalized.getCursor(), normalized.getLimit() + 1, normalized.isBackward()));
        CursorPage<CountedProfile> page = CursorPage.assemble(result.profiles(), normalized);
        List<ProfileListRow> items = page.items().stream().map(this::toProfileListRow).toList();
        return new ProfileResults(new CursorPage<>(items, page.hasNextPage(), page.hasPreviousPage()), result.filteredCount());
    }

    public List<DeviceState> devicesPage(String profileId, List<WindowsProfileStatus> filter, String after, int size) {
        validateCursor(after);
        WindowsMdmProfile profile = profiles.get(profileId);
        String afterOtherId = cursorForStatusGroup(after, OTHER_CURSOR_PREFIX);
        List<Row> rows = new ArrayList<>();
        if (afterOtherId == null && (isEmpty(filter) || filter.contains(FAILED))) {
            rows.addAll(statuses.page(profile.getTenantId(), profileId, List.of(FAILED),
                    cursorForStatusGroup(after, FAILED_CURSOR_PREFIX), size));
        }
        List<WindowsProfileStatus> other = otherStatuses(filter);
        int remaining = size - rows.size();
        if (remaining > 0 && !other.isEmpty()) {
            rows.addAll(statuses.page(profile.getTenantId(), profileId, other, afterOtherId, remaining));
        }
        return rows.stream().map(mapper::toDeviceState).toList();
    }

    public DeviceState failedDevice(String profileId, String machineId) {
        WindowsMdmProfile profile = profiles.get(profileId);
        return statuses.failedDevice(profile.getTenantId(), profileId, machineId).stream()
                .findFirst().map(mapper::toDeviceState)
                .orElseThrow(() -> new NotFoundException("Retry requires an assigned PC in Failed status"));
    }

    public List<DeviceProfile> deviceProfiles(Machine machine) {
        String tenant = tenants.getTenantId();
        if (!tenant.equals(machine.getTenantId())) {
            log.debug("Skipping profiles for a PC outside tenantId={}", tenant);
            return List.of();
        }
        List<DeviceProfile> profiles = new ArrayList<>(diskEncryptionProfile(machine));
        statuses.deviceRows(tenant, machine.getMachineId(), machine.getOrganizationId()).stream()
                .filter(row -> hasText(row.profileName())).map(mapper::toDeviceProfile).forEach(profiles::add);
        return profiles;
    }

    private static List<DeviceProfile> diskEncryptionProfile(Machine machine) {
        DiskEncryptionState state = DiskEncryptionStates.of(machine);
        WindowsProfileStatus status = DISK_ENCRYPTION_PROFILE_STATUS.get(state);
        if (status == null) {
            return List.of();
        }
        String error = DiskEncryptionStates.errorOf(machine);
        Instant updatedAt = DiskEncryptionStates.updatedAt(machine);
        return List.of(new DeviceProfile(null, machine.getMachineId(), DISK_ENCRYPTION_PROFILE, status, error,
                updatedAt));
    }

    public DeviceState pending(String profileId, String machineId) {
        Machine machine = machines.findOnPrimaryByTenantIdAndMachineId(tenants.getTenantId(), machineId)
                .orElseThrow(() -> new NotFoundException("The selected PC was not found"));
        return new DeviceState(profileId, machine, PENDING, null, Instant.now());
    }

    private ProfileListRow toProfileListRow(CountedProfile row) {
        return new ProfileListRow(mapper.toProfile(row.profile(), row.counts()), row.profile().getNameKey());
    }

    private static String cursorForStatusGroup(String cursor, String prefix) {
        return cursor != null && cursor.startsWith(prefix) ? cursor.substring(prefix.length()) : null;
    }

    private static List<WindowsProfileStatus> otherStatuses(List<WindowsProfileStatus> filter) {
        if (isEmpty(filter)) {
            return OTHER_STATUSES;
        }
        return filter.stream().filter(status -> status != FAILED).toList();
    }

    private static void validateCursor(String cursor) {
        if (cursor == null) {
            return;
        }
        boolean hasKnownPrefix = cursor.startsWith(FAILED_CURSOR_PREFIX) || cursor.startsWith(OTHER_CURSOR_PREFIX);
        if (!hasKnownPrefix || !hasText(cursor.substring(CURSOR_PREFIX_LENGTH))) {
            throw new BadRequestException("Invalid MDM profile device cursor");
        }
    }

    /** A profile and its stable key in the ordered list. */
    public record ProfileListRow(Profile profile, String nameKey) {}

    /** The visible profile page and the number of profiles matching the list filters. */
    public record ProfileResults(CursorPage<ProfileListRow> page, int filteredCount) {}

    /** Shows a profile's file, customer assignment, and status totals. */
    public record Profile(String id, String name, String payload, List<String> organizationIds, String createdBy,
                          Instant createdAt, MdmProfileIncidentRule incidentRule, int verified, int verifying, int pending,
                          int failed) {
        @JsonProperty("locUris")
        public List<String> locUris() {
            return WindowsProfilePayloadValidator.readLocUris(payload);
        }

        public String getPlatform() {
            return OsType.WINDOWS.name();
        }

        public String getScope() {
            return SELECTED_ORGANIZATIONS;
        }
    }

    /** Shows how one assigned PC applied a profile. */
    public record DeviceState(String profileId, Machine machine, WindowsProfileStatus status, String detail,
                              Instant updatedAt) {
        public String sortKey() {
            String prefix = status == FAILED ? FAILED_CURSOR_PREFIX : OTHER_CURSOR_PREFIX;
            return prefix + machine.getMachineId();
        }
    }

    /** Shows a profile result on a particular PC, with actions for a current assignment. */
    public record DeviceProfile(String profileId, String machineId, String name, WindowsProfileStatus status,
                                String detail, Instant updatedAt) {}
}
