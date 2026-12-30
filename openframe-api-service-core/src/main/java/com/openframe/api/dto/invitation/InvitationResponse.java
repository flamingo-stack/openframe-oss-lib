package com.openframe.api.dto.invitation;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.openframe.api.dto.Role;
import com.openframe.data.document.access.AccessAssignment;
import lombok.Builder;
import lombok.Data;

import java.time.Instant;
import java.util.List;

@Data
@Builder
public class InvitationResponse {
    private String id;
    private String email;
    private List<Role> roles;
    private Instant createdAt;
    private Instant expiresAt;
    private InvitationStatus status;

    /** The role and customers the invitee gets, for the GraphQL access fields; not part of the REST contract. */
    @JsonIgnore
    private AccessAssignment access;
}


