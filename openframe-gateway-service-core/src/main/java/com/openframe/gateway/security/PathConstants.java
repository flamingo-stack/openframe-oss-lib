package com.openframe.gateway.security;

/**
 * Path-related constants for the Gateway.
 */
public final class PathConstants {

    private PathConstants() {
        // Utility class
    }

    /**
     * Path prefixes for different types of endpoints
     */
    public static final String CLIENTS_PREFIX = "/clients";
    public static final String API_PREFIX = "/api";
    public static final String TOOLS_PREFIX = "/tools";
    public static final String WS_TOOLS_PREFIX = "/ws/tools";
    public static final String CHAT_PREFIX = "/chat";
    public static final String CONTENT_PREFIX = "/content";
    public static final String INSTALLER_FILE_PATH = API_PREFIX + "/installer/file/{token:[A-Za-z0-9]{32}}";
    public static final String INSTALLER_FILE_INFO_PATH = INSTALLER_FILE_PATH + "/info";
}