package com.openframe.api.controller;

import com.openframe.api.dto.invitation.CreateInvitationRequest;
import com.openframe.api.dto.invitation.InvitationPageResponse;
import com.openframe.api.dto.invitation.InvitationResponse;
import com.openframe.api.service.user.InvitationService;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RequiresPermission(Permissions.USERS_AND_ROLES_MANAGE)
@RestController
@RequestMapping("/invitations")
@RequiredArgsConstructor
public class InvitationController {

    private final InvitationService invitationService;

    /** Same grant rules as GraphQL {@code inviteUsers}: naming Admin needs the right to grant Admin. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@grantRules.canInviteOverRest(#request.roles, authentication)")
    public InvitationResponse createInvitation(@Valid @RequestBody CreateInvitationRequest request) {
        return invitationService.createInvitation(request);
    }

    @GetMapping
    @ResponseStatus(HttpStatus.OK)
    @RequiresPermission(Permissions.USERS_AND_ROLES_VIEW)
    public InvitationPageResponse listInvitations(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        return invitationService.listInvitations(page, size);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeInvitation(@PathVariable String id) {
        invitationService.revokeInvitation(id);
    }

    /** Same grant rules as inviting: the stored access is issued again, so it must be within the caller's. */
    @PostMapping("/{id}/resend")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@grantRules.canResendInvitation(#id, authentication)")
    public InvitationResponse resendInvitation(@PathVariable String id) {
        return invitationService.renewInvitation(id);
    }
}
