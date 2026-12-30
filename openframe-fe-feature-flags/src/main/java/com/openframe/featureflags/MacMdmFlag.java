package com.openframe.featureflags;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
public class MacMdmFlag {

    public static final String PREFIX = WindowsMdmProfilesFlag.PREFIX;
    public static final String KEY = "mac-mdm";

    private final String startupValue;
    private final WindowsMdmProfilesFlag windowsMdmProfiles;

    public MacMdmFlag(Environment environment, WindowsMdmProfilesFlag windowsMdmProfiles) {
        this.startupValue = environment.getProperty(PREFIX + "." + KEY);
        this.windowsMdmProfiles = windowsMdmProfiles;
    }

    public boolean isConfigured() {
        return startupValue != null;
    }

    public boolean isEnabled() {
        return Boolean.parseBoolean(startupValue) && windowsMdmProfiles.isEnabled();
    }
}
