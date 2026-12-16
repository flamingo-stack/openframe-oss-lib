package com.openframe.client.service.validator;

import com.openframe.data.document.device.EnrolledVia;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;

import java.util.Map;

public sealed interface RegistrationCredential {

    Map<String, Object> auditDetails();

    @Getter
    @AllArgsConstructor
    @EqualsAndHashCode
    final class TenantKey implements RegistrationCredential {

        private final String secretId;

        @Override
        public Map<String, Object> auditDetails() {
            return Map.of("enrollmentKeyId", secretId);
        }
    }

    @Getter
    @AllArgsConstructor
    @EqualsAndHashCode
    final class Ticket implements RegistrationCredential {

        private final String ticketId;
        private final String codeId;
        private final String organizationId;
        private final String issuedBy;

        @Override
        public Map<String, Object> auditDetails() {
            return Map.of("installCodeId", codeId, "registrationTicketId", ticketId);
        }

        public EnrolledVia enrolledVia() {
            return new EnrolledVia(codeId, issuedBy);
        }
    }
}
