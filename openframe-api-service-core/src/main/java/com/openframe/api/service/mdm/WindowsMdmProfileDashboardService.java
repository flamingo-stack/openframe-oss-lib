package com.openframe.api.service.mdm;

import com.openframe.api.dto.shared.CursorCodec;
import com.openframe.api.dto.shared.MutationDeleteInput;
import com.openframe.api.dto.shared.MutationDeletePayload;
import com.openframe.api.service.mdm.WindowsMdmProfileReader.DeviceState;
import com.openframe.api.service.mdm.WindowsMdmProfileReader.Profile;
import com.openframe.core.exception.BadRequestException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.core.exception.UnauthorizedException;
import com.openframe.data.document.device.Machine;
import com.openframe.data.document.device.mdm.MdmProfileIncidentRule;
import com.openframe.data.document.device.mdm.MdmProfileSeverity;
import com.openframe.data.document.device.mdm.WindowsProfileStatus;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.document.rmm.script.OsType;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.featureflags.WindowsMdmProfilesFlag;
import com.openframe.security.authentication.AuthPrincipal;
import graphql.relay.Connection;
import graphql.relay.DefaultConnection;
import graphql.relay.DefaultConnectionCursor;
import graphql.relay.DefaultEdge;
import graphql.relay.DefaultPageInfo;
import graphql.relay.Edge;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import static com.openframe.api.service.mdm.WindowsMdmProfileReader.SELECTED_ORGANIZATIONS;
import static com.openframe.api.support.CurrentPrincipalSupport.requireHumanUserId;
import static com.openframe.api.support.CurrentPrincipalSupport.requireTenantId;
import static com.openframe.graphql.relay.NodeType.MACHINE;
import static com.openframe.graphql.relay.NodeType.ORGANIZATION;
import static com.openframe.graphql.relay.NodeType.TICKET_STATUS_DEFINITION;
import static com.openframe.graphql.relay.NodeType.USER;

/** Serves profile management and device status in the technician dashboard. */
@Service
@Slf4j
@RequiredArgsConstructor
public class WindowsMdmProfileDashboardService {

    private static final int MIN_PAGE_SIZE = 1;
    private static final int DEFAULT_PAGE_SIZE = 25;
    private static final int MAX_PAGE_SIZE = 100;

    private final WindowsMdmProfileService profiles;
    private final WindowsMdmProfileReader reader;
    private final WindowsDeviceMdmReader deviceMdm;
    private final RelayIdCodec ids;
    private final TenantIdProvider tenants;
    private final WindowsMdmProfileInputMapper mapper;
    private final WindowsMdmProfilesFlag availability;

    public List<Profile> listWindowsProfilesForPlatform(String platform, AuthPrincipal principal) {
        requireProfileAccess(principal);
        if (platform != null && !OsType.WINDOWS.name().equals(platform)) {
            log.debug("No Windows MDM profiles are applicable to platform={}", platform);
            return List.of();
        }
        return reader.views(profiles.list());
    }

    public Profile findWindowsProfileById(String id, AuthPrincipal principal) {
        requireProfileAccess(principal);
        try {
            return reader.view(profiles.get(id));
        } catch (NotFoundException missing) {
            log.debug("No visible Windows MDM profile for profileId={}", id);
            return null;
        }
    }

    public MdmProfileIncidentRule getWindowsProfileIncidentDefaults(AuthPrincipal principal) {
        requireProfileAccess(principal);
        return profiles.defaults();
    }

    public CompletableFuture<Integer> loadCustomerEnrolledWindowsDeviceCount(
            Organization customer, AuthPrincipal principal, Function<String, CompletableFuture<Integer>> load) {
        if (!availability.isEnabled()) {
            return CompletableFuture.completedFuture(null);
        }
        requireCurrentTenantUserId(principal);
        if (!tenants.getTenantId().equals(customer.getTenantId())) {
            return CompletableFuture.completedFuture(null);
        }
        return load.apply(customer.getOrganizationId());
    }

    public Connection<DeviceState> getWindowsProfileDevicePage(
            String profileId, List<WindowsProfileStatus> statuses, Integer first, String after, AuthPrincipal principal) {
        requireProfileAccess(principal);
        String cursor = decodeDevicePageCursor(after);
        int size = resolveDevicePageSize(first);
        List<DeviceState> matching = reader.devicesPage(profileId, statuses, cursor, size + 1);
        List<Edge<DeviceState>> edges = matching.stream().limit(size).map(WindowsMdmProfileDashboardService::toDeviceResultEdge).toList();
        return new DefaultConnection<>(edges, devicePageInfo(edges, cursor != null, matching.size() > size));
    }

    public Profile createWindowsProfile(CreateInput input, AuthPrincipal principal) {
        String actor = requireProfileAccess(principal);
        requireSelectedOrganizationsScope(input.scope());
        if (!OsType.WINDOWS.name().equals(input.platform())) {
            throw new BadRequestException("This operation supports Windows MDM profiles");
        }
        return reader.view(profiles.create(mapper.toCreateCommand(input, actor, ids)));
    }

    public Profile updateWindowsProfileAssignmentAndIncidentRule(UpdateInput input, AuthPrincipal principal) {
        requireProfileAccess(principal);
        requireSelectedOrganizationsScope(input.scope());
        return reader.view(profiles.update(input.id(), ids.decodeAll(input.organizationIds(), ORGANIZATION),
                mapper.toIncidentRule(input.incidentRule(), ids)));
    }

    public MutationDeletePayload deleteWindowsProfile(MutationDeleteInput input, AuthPrincipal principal) {
        requireProfileAccess(principal);
        return MutationDeletePayload.success(profiles.delete(input.getId()));
    }

    public DeviceState retryWindowsProfileOnDevice(String profileId, String machineId, AuthPrincipal principal) {
        requireProfileAccess(principal);
        return reader.pending(profileId, profiles.retry(profileId, ids.decode(machineId, MACHINE)));
    }

    public MdmProfileIncidentRule updateWindowsProfileIncidentDefaults(
            RuleInput input, Boolean applyToExisting, AuthPrincipal principal) {
        requireProfileAccess(principal);
        return profiles.updateDefaults(mapper.toIncidentRule(input, ids), Boolean.TRUE.equals(applyToExisting));
    }

    public WindowsDeviceMdmReader.View findWindowsDeviceMdmView(Machine machine, AuthPrincipal principal) {
        if (!availability.isEnabled()) {
            return null;
        }
        requireCurrentTenantUserId(principal);
        if (machine == null || machine.getOsType() != OsType.WINDOWS) {
            return null;
        }
        return deviceMdm.read(machine);
    }

    public String encodeIncidentTicketStatusId(MdmProfileIncidentRule rule) {
        if (rule == null || rule.ticketStatusId() == null) {
            return null;
        }
        return ids.encode(TICKET_STATUS_DEFINITION, rule.ticketStatusId());
    }

    public String encodeIncidentTicketAssigneeId(MdmProfileIncidentRule rule) {
        if (rule == null || rule.ticketAssigneeId() == null) {
            return null;
        }
        return ids.encode(USER, rule.ticketAssigneeId());
    }

    private String requireProfileAccess(AuthPrincipal principal) {
        String actor = requireCurrentTenantUserId(principal);
        if (!availability.isEnabled()) {
            throw new BadRequestException(WindowsMdmProfilesFlag.DISABLED_MESSAGE);
        }
        return actor;
    }

    private String requireCurrentTenantUserId(AuthPrincipal principal) {
        String actor = requireHumanUserId(principal);
        if (!tenants.getTenantId().equals(requireTenantId(principal))) {
            throw new UnauthorizedException("The profile tenant does not match the request");
        }
        return actor;
    }

    private static String decodeDevicePageCursor(String after) {
        String cursor = CursorCodec.decode(after);
        if (after != null && cursor == null) {
            throw new BadRequestException("Invalid MDM profile device cursor");
        }
        return cursor;
    }

    private static int resolveDevicePageSize(Integer first) {
        int size = first == null ? DEFAULT_PAGE_SIZE : first;
        if (size < MIN_PAGE_SIZE || size > MAX_PAGE_SIZE) {
            throw new BadRequestException("Request between " + MIN_PAGE_SIZE + " and " + MAX_PAGE_SIZE + " profile devices");
        }
        return size;
    }

    private static Edge<DeviceState> toDeviceResultEdge(DeviceState row) {
        return new DefaultEdge<>(row, new DefaultConnectionCursor(CursorCodec.encode(row.sortKey())));
    }

    private static DefaultPageInfo devicePageInfo(List<Edge<DeviceState>> edges, boolean hasPreviousPage, boolean hasNextPage) {
        if (edges.isEmpty()) {
            return new DefaultPageInfo(null, null, hasPreviousPage, hasNextPage);
        }
        return new DefaultPageInfo(edges.getFirst().getCursor(), edges.getLast().getCursor(), hasPreviousPage, hasNextPage);
    }

    private static void requireSelectedOrganizationsScope(String scope) {
        if (!SELECTED_ORGANIZATIONS.equals(scope)) {
            throw new BadRequestException("Select the customers that should receive this profile");
        }
    }

    /** The profile file and selected customers submitted by a technician. */
    public record CreateInput(String name, String platform, String payload, String scope, List<String> organizationIds,
                              RuleInput incidentRule) {}

    /** Changes to the customers or incident settings of an existing profile. */
    public record UpdateInput(String id, String scope, List<String> organizationIds, RuleInput incidentRule) {}

    /** The incident and optional ticket settings submitted by a technician. */
    public record RuleInput(boolean createIncident, MdmProfileSeverity severity, boolean createTicket, String ticketStatusId,
                            String ticketAssigneeId) {}
}
