package com.openframe.api.service.installer;

import com.openframe.core.service.SecretKeyGenerator;
import lombok.experimental.UtilityClass;

@UtilityClass
public class InstallerLinkCode {

    private static final String SEED_LABEL = "openframe-installer-link-code:";

    public static String of(String token) {
        return SecretKeyGenerator.derive(SEED_LABEL + token);
    }
}
