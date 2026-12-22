package com.openframe.api.dto.access;

import com.openframe.data.document.access.AccessPreset;

/**
 * The tenant's default access for new people.
 *
 * @param preset  the preset the tenant chose, or the default
 * @param applies whether new people get it now; false while the roles flag is off, when they get Admin
 */
public record DefaultAccessView(AccessPreset preset, boolean applies) {
}
