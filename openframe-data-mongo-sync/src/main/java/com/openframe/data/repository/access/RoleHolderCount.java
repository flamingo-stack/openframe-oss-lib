package com.openframe.data.repository.access;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;

/** How many people, invitations or keys hold one role: a row of a grouped count by {@code access.roleId}. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RoleHolderCount {

    /** The role id the holders carry. */
    @Id
    private String roleId;

    /** How many hold it. */
    private long count;
}
