package com.openframe.authz.service.validation;

import com.openframe.core.exception.AuthFlowException;
import com.openframe.core.exception.NotFoundException;
import com.openframe.core.util.InvitationAcceptToken;
import com.openframe.data.document.auth.AuthInvitation;
import com.openframe.data.repository.auth.AuthInvitationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Instant;

import static com.openframe.core.exception.AuthErrorCode.INVITATION_EXPIRED;
import static com.openframe.core.exception.AuthErrorCode.INVITATION_USED;
import static com.openframe.data.document.user.InvitationStatus.PENDING;

@Service
@RequiredArgsConstructor
public class InvitationValidator {

    private static final String NOT_FOUND = "Invitation not found";

    private final AuthInvitationRepository invitationRepository;

    /**
     * Finds the invitation an accept link points to. The link carries the accept token from the invitation
     * email; the invitation's id never opens it, because the inviting tenant can read ids.
     */
    public AuthInvitation load(String acceptReference) {
        if (!StringUtils.hasText(acceptReference)) {
            throw new NotFoundException(NOT_FOUND);
        }
        String tokenHash = InvitationAcceptToken.hash(acceptReference);
        return invitationRepository.findByAcceptTokenHash(tokenHash)
                .orElseThrow(() -> new NotFoundException(NOT_FOUND));
    }

    public AuthInvitation loadAndEnsureAcceptable(String acceptReference) {
        AuthInvitation inv = load(acceptReference);
        ensureAcceptable(inv);
        return inv;
    }

    public void ensureAcceptable(AuthInvitation inv) {
        if (inv.getStatus() != PENDING) {
            throw new AuthFlowException(INVITATION_USED, "Invitation already used or revoked");
        }
        if (inv.getExpiresAt() != null && inv.getExpiresAt().isBefore(Instant.now())) {
            throw new AuthFlowException(INVITATION_EXPIRED, "Invitation expired");
        }
    }
}

