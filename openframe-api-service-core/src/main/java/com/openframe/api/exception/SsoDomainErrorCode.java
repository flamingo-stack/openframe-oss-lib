package com.openframe.api.exception;

import com.openframe.core.exception.ApiErrorCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * Why a request about the verification of an SSO domain was refused.
 */
@Getter
@AllArgsConstructor
public enum SsoDomainErrorCode implements ApiErrorCode {

    DOMAIN_VERIFICATION_DISABLED("SSO_DOMAIN_VERIFICATION_DISABLED", 409),
    DOMAIN_NOT_LISTED("SSO_DOMAIN_NOT_LISTED", 404),
    TXT_RECORD_NOT_FOUND("SSO_DOMAIN_TXT_RECORD_NOT_FOUND", 409),
    NO_VERIFIED_DOMAIN("SSO_NO_VERIFIED_DOMAIN", 409),
    DOMAIN_VERIFIED_ELSEWHERE("SSO_DOMAIN_VERIFIED_ELSEWHERE", 409);

    private final String code;
    private final int httpStatus;
}
