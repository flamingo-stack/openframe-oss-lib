package com.openframe.api.dto.invitation;

import com.openframe.api.dto.access.AccessAssignmentInput;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InviteUsersInput {
    @NotNull
    @Size(min = 1, max = 100)
    private List<String> emails;

    /** The role and customers every invitee gets; null is the tenant's default. */
    @Valid
    private AccessAssignmentInput access;
}
