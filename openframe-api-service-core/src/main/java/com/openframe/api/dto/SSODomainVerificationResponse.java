package com.openframe.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Where one allowed domain stands, and for a pending one the DNS TXT record that verifies it.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SSODomainVerificationResponse {
    private String domain;
    private SSODomainVerificationStatus status;
    /** Name of the TXT record to create; null once the domain is verified. */
    private String txtRecordName;
    /** Value of the TXT record to create; null once the domain is verified. */
    private String txtRecordValue;
}
