package com.openframe.data.document.installer;

import com.openframe.data.document.CustomerScoped;
import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@CustomerScoped
@Document(collection = "registration_tickets")
@CompoundIndex(name = "tenant_ticketHash_idx", def = "{'tenantId':1,'ticketHash':1}", unique = true)
public class RegistrationTicket implements TenantScoped {

    @Id
    private String id;
    private String tenantId;
    private String ticketHash;
    private String codeId;
    private String organizationId;
    private String userId;
    private Instant createdAt;
    @Indexed(name = "registration_ticket_ttl", expireAfterSeconds = 0)
    private Instant expiresAt;
    private Instant usedAt;
}
