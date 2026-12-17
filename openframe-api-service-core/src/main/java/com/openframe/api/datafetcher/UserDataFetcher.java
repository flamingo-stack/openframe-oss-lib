package com.openframe.api.datafetcher;

import com.netflix.graphql.dgs.DgsComponent;
import com.netflix.graphql.dgs.DgsMutation;
import com.netflix.graphql.dgs.DgsQuery;
import com.netflix.graphql.dgs.InputArgument;
import com.openframe.api.dto.CountedGenericConnection;
import com.openframe.api.dto.GenericEdge;
import com.openframe.api.dto.shared.ConnectionArgs;
import com.openframe.api.dto.shared.CursorPaginationCriteria;
import com.openframe.api.dto.user.DeleteUserInput;
import com.openframe.api.dto.user.TransferOwnershipInput;
import com.openframe.api.dto.user.TransferOwnershipPayload;
import com.openframe.api.dto.user.UpdateUserInput;
import com.openframe.api.dto.user.UpdateUserRequest;
import com.openframe.api.dto.user.UserFilterInput;
import com.openframe.api.dto.user.UserFilters;
import com.openframe.api.dto.user.UserPayload;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.mapper.GraphQLUserMapper;
import com.openframe.api.service.user.UserService;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import com.openframe.security.authentication.AuthPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;

import static com.openframe.api.support.CurrentPrincipalSupport.requireHumanUserId;
import static com.openframe.graphql.relay.NodeType.USER;

@RequiresPermission(Permissions.USERS_AND_ROLES_VIEW)
@DgsComponent
@RequiredArgsConstructor
@Slf4j
@Validated
public class UserDataFetcher {

    /** A search is a few words typed into a box; anything longer is not one. */
    private static final int MAX_SEARCH_LENGTH = 200;

    private final UserService userService;
    private final GraphQLUserMapper mapper;
    private final RelayIdCodec relayIdCodec;

    @DgsQuery
    public CountedGenericConnection<GenericEdge<UserResponse>> users(
            @InputArgument UserFilterInput filter,
            @InputArgument @Size(max = MAX_SEARCH_LENGTH) String search,
            @InputArgument Integer first,
            @InputArgument String after,
            @InputArgument Integer last,
            @InputArgument String before) {
        log.debug("Fetching users: filter={}, search={}, first={}, after={}, last={}, before={}",
                filter, search, first, after, last, before);
        CursorPaginationCriteria pagination = CursorPaginationCriteria.fromConnectionArgs(
                ConnectionArgs.builder().first(first).after(after).last(last).before(before).build());
        return mapper.toUserConnection(userService.queryUsers(withRawIds(filter), search, pagination));
    }

    @DgsQuery
    public UserFilters userFilters(@InputArgument UserFilterInput filter,
                                   @InputArgument @Size(max = MAX_SEARCH_LENGTH) String search) {
        return userService.userFilters(withRawIds(filter), search);
    }

    private UserFilterInput withRawIds(UserFilterInput filter) {
        if (filter == null || filter.getExcludeIds() == null) {
            return filter;
        }
        return UserFilterInput.builder()
                .statuses(filter.getStatuses())
                .roles(filter.getRoles())
                .excludeIds(relayIdCodec.decodeAll(filter.getExcludeIds(), USER))
                .build();
    }

    @DgsMutation
    @PreAuthorize("hasAuthority('USERS_AND_ROLES_MANAGE') or @userAccess.isSelf(#input.id, authentication)")
    public UserPayload updateUser(@InputArgument @Valid UpdateUserInput input) {
        String id = relayIdCodec.decode(input.getId(), USER);
        UpdateUserRequest request = new UpdateUserRequest();
        request.setFirstName(input.getFirstName());
        request.setLastName(input.getLastName());
        return new UserPayload(userService.updateUser(id, request));
    }

    @DgsMutation
    @PreAuthorize("hasAuthority('USERS_AND_ROLES_MANAGE') or @userAccess.isSelf(#input.id, authentication)")
    public UserPayload deleteUser(@InputArgument @Valid DeleteUserInput input,
                                  @AuthenticationPrincipal AuthPrincipal principal) {
        String id = relayIdCodec.decode(input.getId(), USER);
        if (requireHumanUserId(principal).equals(id)) {
            userService.deleteOwnAccount(id);
        } else {
            userService.deleteUser(id);
        }
        return new UserPayload(userService.getUserById(id));
    }

    @DgsMutation
    @RequiresPermission(Permissions.OWNERSHIP_TRANSFER)
    public TransferOwnershipPayload transferOwnership(@InputArgument @Valid TransferOwnershipInput input,
                                                      @AuthenticationPrincipal AuthPrincipal principal) {
        String requesterId = requireHumanUserId(principal);
        String newOwnerId = relayIdCodec.decode(input.getNewOwnerId(), USER);
        userService.transferOwnership(newOwnerId, requesterId);
        return new TransferOwnershipPayload(userService.getUserById(requesterId), userService.getUserById(newOwnerId));
    }
}
