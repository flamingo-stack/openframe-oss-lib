package com.openframe.client.service.validator;

import com.openframe.data.document.device.EnrolledVia;

import java.util.Map;

public sealed interface RegistrationCredential {

    Map<String, Object> auditDetails();

    record TenantKey(String secretId) implements RegistrationCredential {

        @Override
        public Map<String, Object> auditDetails() {
            return Map.of("enrollmentKeyId", secretId);
        }
    }

    record Ticket(String ticketId, String codeId, String organizationId, String issuedBy) implements RegistrationCredential {

        @Override
        public Map<String, Object> auditDetails() {
            return Map.of("installCodeId", codeId, "registrationTicketId", ticketId);
        }

        public EnrolledVia enrolledVia() {
            return new EnrolledVia(codeId, issuedBy);
        }
    }
}
