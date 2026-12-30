package com.openframe.api.dto.me;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.openframe.api.dto.access.AreaLevel;
import com.openframe.api.dto.access.CustomersView;

import java.util.List;

/**
 * The access fields of {@code /me} for the frontend's permission gates (design doc #55, section 5). Every key is
 * always present, null included.
 *
 * @param type        STAFF, MINGO, API_KEY, DEVICE, FAE or SYSTEM
 * @param role        the caller's role; null without one, or for a role that no longer exists
 * @param levels      every area with its level, None included; empty without a role
 * @param customers   all customers, or the listed ones by global id and name
 * @param permissions the catalogue permissions the backend checks, Manage including View
 * @param features    the switches the frontend follows
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record MeAccessView(String type, MeRoleView role, List<AreaLevel> levels, CustomersView customers,
                           List<String> permissions, MeFeaturesView features) {
}
