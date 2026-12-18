package com.openframe.api.service.installer;

import lombok.experimental.UtilityClass;

import java.util.regex.Pattern;

@UtilityClass
class InstallerHosts {

    private static final Pattern HOST_NAME = Pattern.compile("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*");

    static boolean isHostName(String domain) {
        return domain != null && HOST_NAME.matcher(domain).matches();
    }
}
