package com.openframe.api.dto.access;

import com.openframe.api.dto.user.UserResponse;

/** The person after {@code setUserAccess}. */
public record SetUserAccessPayload(UserResponse user) {
}
