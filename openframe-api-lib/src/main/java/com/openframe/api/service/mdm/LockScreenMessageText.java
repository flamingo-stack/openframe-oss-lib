package com.openframe.api.service.mdm;

import com.openframe.core.exception.BadRequestException;
import org.apache.commons.lang3.StringUtils;

final class LockScreenMessageText {

    static final int MAX_LENGTH = 240;

    private static final String WINDOWS_LINE_BREAK = "\r\n";
    private static final String LINE_BREAK = "\n";

    private LockScreenMessageText() {
    }

    static String of(String message) {
        if (StringUtils.isBlank(message)) {
            return null;
        }
        String text = message.replace(WINDOWS_LINE_BREAK, LINE_BREAK);
        if (text.codePointCount(0, text.length()) > MAX_LENGTH) {
            throw new BadRequestException("The lock screen message is longer than " + MAX_LENGTH + " characters");
        }
        if (text.codePoints().anyMatch(LockScreenMessageText::isRefused)) {
            throw new BadRequestException(
                    "The lock screen message has a control character other than a line break, or broken text");
        }
        return text;
    }

    private static boolean isRefused(int codePoint) {
        boolean control = codePoint != '\n' && Character.isISOControl(codePoint);
        return control || Character.isSurrogate((char) codePoint);
    }
}
