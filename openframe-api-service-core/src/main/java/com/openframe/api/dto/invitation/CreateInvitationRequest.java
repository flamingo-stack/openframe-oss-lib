package com.openframe.api.dto.invitation;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.openframe.api.dto.Role;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.core.validation.ValidEmail;
import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class CreateInvitationRequest {
    @ValidEmail
    private String email;

    private List<Role> roles;

    /**
     * The role and customers, set by the service after the grant rules passed; never read from a REST body,
     * which goes through no grant rules. Takes precedence over {@link #roles}.
     */
    @JsonIgnore
    private AccessAssignment access;
}


