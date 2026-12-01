package com.openframe.core.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Locale;

import static com.openframe.core.util.SlugUtil.toSlug;

@Component
public class TenantDomainValidator implements ConstraintValidator<TenantDomain, String> {

    private static final int MAX_LABEL_LENGTH = 63;

    @Value("${openframe.tenancy.base-domain:}")
    private String baseDomain;

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null) {
            return false;
        }
        String candidate = value.toLowerCase(Locale.ROOT);
        if (!candidate.endsWith(baseDomain)) {
            return false;
        }

        String slugPart = candidate.substring(0, candidate.length() - baseDomain.length());
        if (slugPart.endsWith(".")) slugPart = slugPart.substring(0, slugPart.length() - 1);

        if (slugPart.isEmpty() || slugPart.length() > MAX_LABEL_LENGTH || slugPart.contains(".")) return false;
        return toSlug(slugPart).equals(slugPart);
    }
}
