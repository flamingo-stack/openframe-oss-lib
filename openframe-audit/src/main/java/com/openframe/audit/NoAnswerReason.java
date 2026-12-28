package com.openframe.audit;

import lombok.experimental.UtilityClass;

import java.util.concurrent.TimeUnit;

@UtilityClass
public class NoAnswerReason {

    public String after(long seconds) {
        long minutes = Math.ceilDiv(seconds, TimeUnit.MINUTES.toSeconds(1));
        return "No answer in %d minutes".formatted(minutes);
    }
}
