package com.openframe.authz.support;

import org.springframework.validation.Errors;
import org.springframework.validation.Validator;

public final class BindingOnlyValidator implements Validator {

    @Override
    public boolean supports(Class<?> clazz) {
        return false;
    }

    @Override
    public void validate(Object target, Errors errors) {
    }
}
