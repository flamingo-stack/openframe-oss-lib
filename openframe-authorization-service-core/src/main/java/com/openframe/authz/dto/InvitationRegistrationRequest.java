package com.openframe.authz.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.openframe.authz.security.SsoAcceptor;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

import java.util.UUID;

@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
@AllArgsConstructor
@SuperBuilder
public class InvitationRegistrationRequest extends CoreUserRequest {

    /**
     * Builds the request an SSO callback finalizes with: names resolved by the caller (token vs
     * Apple form-param fallback differs by flow), a random password (SSO users never use it), and
     * the invitation's own email/tenant filled in by {@code InvitationRegistrationService}.
     */
    public static InvitationRegistrationRequest fromSso(String invitationId, String firstName, String lastName,
                                                        String pictureUrl, boolean switchTenant,
                                                        String providerEmail) {
        return InvitationRegistrationRequest.builder()
                .invitationId(invitationId)
                .firstName(firstName != null ? firstName : "")
                .lastName(lastName != null ? lastName : "")
                .password(UUID.randomUUID().toString())
                .pictureUrl(pictureUrl)
                .switchTenant(switchTenant)
                .providerEmail(providerEmail)
                .build();
    }

    @NotBlank
    private String invitationId;

    private Boolean switchTenant;

    @JsonIgnore
    private String providerEmail;

    /** Set only by the SSO callbacks, never from a request body: what the sign-in proves about the acceptor */
    @JsonIgnore
    private SsoAcceptor ssoAcceptor;

    @JsonIgnore
    private boolean agreeTerms;
}


