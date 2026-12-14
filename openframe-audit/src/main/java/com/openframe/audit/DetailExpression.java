package com.openframe.audit;

import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

public record DetailExpression(String key, String expression) {

    private static final String SEPARATOR = "=";

    public static List<DetailExpression> allOf(Audited audited) {
        Stream<DetailExpression> written = Arrays.stream(audited.details()).map(DetailExpression::parse);
        Stream<DetailExpression> keyed = Arrays.stream(audited.keyedDetails()).map(DetailExpression::of);
        return Stream.concat(written, keyed).toList();
    }

    static DetailExpression parse(String entry) {
        int separator = entry.indexOf(SEPARATOR);
        String key = entry.substring(0, Math.max(separator, 0));
        return new DetailExpression(key.trim(), entry.substring(separator + 1).trim());
    }

    private static DetailExpression of(AuditDetail detail) {
        return new DetailExpression(detail.key().getKey(), detail.value());
    }

    boolean hasKeyAndExpression() {
        return StringUtils.hasText(key) && StringUtils.hasText(expression);
    }
}
