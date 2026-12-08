package com.openframe.authz.security;

import com.openframe.data.document.auth.AuthUser;

/**
 * What the provider vouched for about the person who accepts an invitation with SSO: the email it
 * asserted, whether that email is trusted for routing into an existing account, and the user this
 * provider identity is already linked to, if any.
 */
public record SsoAcceptor(String providerEmail, boolean emailTrusted, String linkedUserId) {

    /**
     * Whether this sign-in proves control of an existing account: the identity is linked to it, or
     * the provider vouches for an email equal to the account's. An invitation id alone proves
     * neither, because the inviter knows it too.
     */
    public boolean controls(AuthUser account) {
        if (account.getId().equals(linkedUserId)) {
            return true;
        }
        return emailTrusted && providerEmail != null && providerEmail.equalsIgnoreCase(account.getEmail());
    }
}
