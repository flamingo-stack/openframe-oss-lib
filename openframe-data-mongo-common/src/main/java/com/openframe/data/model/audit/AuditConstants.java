package com.openframe.data.model.audit;

import lombok.experimental.UtilityClass;

import java.time.Duration;

@UtilityClass
public class AuditConstants {

    public static final String CLIENT_IP_HEADER = "X-Client-Ip";
    public static final String PROBED_PATH_HEADER = "X-Probed-Path";
    public static final String REQUEST_ID_HEADER = "X-Request-Id";
    public static final String USER_AGENT_HEADER = "User-Agent";
    public static final String SESSION_CLAIM = "sid";
    public static final String SESSION_ATTRIBUTE = "openframe.audit.session";
    public static final String ACTOR_ATTRIBUTE = "openframe.audit.actor";
    public static final Duration ONCE_WINDOW = Duration.ofHours(1);
    public static final String UNEXPECTED_FAILURE_REASON = "Something went wrong";
    public static final String TOO_MANY_REQUESTS_REASON = "Too many requests";
}
