package com.openframe.featureflags;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** Captures the startup switch that controls Windows configuration profile availability. */
@Component
public class WindowsMdmProfilesFlag {

    public static final String DISABLED_MESSAGE = "Windows MDM profiles are disabled";
    public static final String PREFIX = "openframe.fe-feature-flag";
    public static final String KEY = "windows-mdm-profiles";

    private final String startupValue;

    public WindowsMdmProfilesFlag(Environment environment) {
        this.startupValue = environment.getProperty(PREFIX + "." + KEY);
    }

    public boolean isConfigured() {
        return startupValue != null;
    }

    public boolean isEnabled() {
        return Boolean.parseBoolean(startupValue);
    }
}
