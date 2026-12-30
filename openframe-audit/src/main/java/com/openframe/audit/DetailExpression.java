package com.openframe.audit;

import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.List;

public record DetailExpression(String key, String expression, boolean onlyWhenNoResult) {

    public static List<DetailExpression> allOf(Audited audited) {
        return Arrays.stream(audited.details()).map(DetailExpression::of).toList();
    }

    private static DetailExpression of(AuditDetail detail) {
        return new DetailExpression(detail.key().getKey(), detail.value(), detail.onlyWhenNoResult());
    }

    boolean hasExpression() {
        return StringUtils.hasText(expression);
    }

    boolean isStoredFor(Object result) {
        return result == null || !onlyWhenNoResult;
    }
}
