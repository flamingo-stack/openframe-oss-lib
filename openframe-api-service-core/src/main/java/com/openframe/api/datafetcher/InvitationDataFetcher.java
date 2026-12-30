package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.CountedGenericConnection;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.access.AccessAssignmentInput;
import com.openframe.api.dto.invitation.InvitationFilterInput;
import com.openframe.api.dto.invitation.InvitationFilters;
import com.openframe.api.dto.invitation.InvitationIdInput;
import com.openframe.api.dto.invitation.InvitationResponse;
import com.openframe.api.dto.invitation.InviteUsersInput;
import com.openframe.api.dto.invitation.InviteUsersPayload;
import com.openframe.api.dto.invitation.ResendInvitationPayload;
import com.openframe.api.dto.invitation.RevokeInvitationPayload;
import com.openframe.api.dto.shared.ConnectionArgs;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.mapper.GraphQLAccessMapper;
import com.openframe.api.mapper.GraphQLUserMapper;
import com.openframe.api.service.access.MemberAssignment;
import com.openframe.api.service.user.InvitationService;
import com.openframe.api.service.user.InvitationService.InviteUsersResult;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;

import static com.openframe.graphql.relay.NodeType.INVITATION;

@RequiresPermission(Permissions.USERS_AND_ROLES_VIEW)
@DgsComponent
@RequiredArgsConstructor
@Slf4j
@Validated
public class InvitationDataFetcher {

    /** A search is a few words typed into a box; anything longer is not one. */
    private static final int MAX_SEARCH_LENGTH = 200;

    private final InvitationService invitationService;
    private final GraphQLUserMapper mapper;
    private final RelayIdCodec relayIdCodec;
    private final GraphQLAccessMapper accessMapper;

    @DgsQuery
    public CountedGenericConnection<GenericEdge<InvitationResponse>> invitations(
            @InputArgument InvitationFilterInput filter,
            @InputArgument @Size(max = MAX_SEARCH_LENGTH) String search,
            @InputArgument Integer first,
            @InputArgument String after,
            @InputArgument Integer last,
            @InputArgument String before) {
        log.debug("Fetching invitations: filter={}, search={}, first={}, after={}, last={}, before={}",
                filter, search, first, after, last, before);
        CursorPaginationCriteria pagination = CursorPaginationCriteria.fromConnectionArgs(
                ConnectionArgs.builder().first(first).after(after).last(last).before(before).build());
        return mapper.toInvitationConnection(invitationService.queryInvitations(filter, search, pagination));
    }

    @DgsQuery
    public InvitationFilters invitationFilters(@InputArgument InvitationFilterInput filter,
                                               @InputArgument @Size(max = MAX_SEARCH_LENGTH) String search) {
        return invitationService.invitationFilters(filter, search);
    }

    /**
     * The grant rules decide the access every invitee gets (the one sent, or the tenant's default): the caller
     * manages people and gives nothing above their own. With roles off the default is today's Admin, which an
     * Admin or Owner may always give.
     */
    @DgsMutation
    @PreAuthorize("@grantRules.canInvite(#input.access, authentication)")
    public InviteUsersPayload inviteUsers(@InputArgument @Valid InviteUsersInput input) {
        InviteUsersResult result = input.getAccess() == null
                ? invitationService.inviteUsers(input.getEmails())
                : invitationService.inviteUsers(input.getEmails(), requested(input.getAccess()));
        return InviteUsersPayload.builder()
                .invitationEdges(result.invitations().stream().map(mapper::toInvitationEdge).toList())
                .userErrors(result.errors())
                .build();
    }

    /** The access an input asks for. */
    private MemberAssignment requested(AccessAssignmentInput access) {
        return MemberAssignment.of(access.getRoleId(), accessMapper.toScope(access.getCustomers()));
    }

    @DgsMutation
    @RequiresPermission(Permissions.USERS_AND_ROLES_MANAGE)
    public RevokeInvitationPayload revokeInvitation(@InputArgument @Valid InvitationIdInput input) {
        String id = relayIdCodec.decode(input.getId(), INVITATION);
        invitationService.revokeInvitation(id);
        return new RevokeInvitationPayload(relayIdCodec.encode(INVITATION, id));
    }

    /** Same grant rules as inviteUsers: the stored access is issued again, so it must be within the caller's. */
    @DgsMutation
    @PreAuthorize("@grantRules.canResendInvitation(#input.id, authentication)")
    public ResendInvitationPayload resendInvitation(@InputArgument @Valid InvitationIdInput input) {
        String id = relayIdCodec.decode(input.getId(), INVITATION);
        InvitationResponse created = invitationService.renewInvitation(id);
        return new ResendInvitationPayload(mapper.toInvitationEdge(created), relayIdCodec.encode(INVITATION, id));
    }
}
