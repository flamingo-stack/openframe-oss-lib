package com.openframe.core.util;

import lombok.experimental.UtilityClass;
import org.springframework.util.StringUtils;

@UtilityClass
public class ClientIps {

    public static String of(String edgeClientIp, String socketAddress) {
        return StringUtils.hasText(edgeClientIp) ? edgeClientIp.trim() : socketAddress;
    }
}
