package com.openframe.audit;

import java.util.concurrent.TimeUnit;

public final class NoAnswerReason {

    private static final String NO_ANSWER = "No answer in %d minutes";

    private NoAnswerReason() {
    }

    public static String after(long seconds) {
        long minutes = Math.ceilDiv(seconds, TimeUnit.MINUTES.toSeconds(1));
        return NO_ANSWER.formatted(minutes);
    }
}
