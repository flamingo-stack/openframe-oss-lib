package com.openframe.data.document.user;
import com.openframe.data.document.TenantScoped;
import com.openframe.data.document.access.AccessAssignment;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
@Data
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "invitations")
public class Invitation implements TenantScoped {
    @Id
    private String id;
    @Indexed
    private String tenantId;
    @Indexed
    private String email;
    @Builder.Default
    private List<UserRole> roles = new ArrayList<>();
    /**
     * The role and customers from RBAC; null keeps today's meaning: Admin or Owner (from {@code roles}) with
     * every customer.
     */
    private AccessAssignment access;
    private Instant expiresAt;

    /**
     * Hash of the token the invitation email carries ({@code InvitationAcceptToken}); the invitation is
     * accepted with that token, not with its id. Null on invitations sent before the token existed.
     */
    private String acceptTokenHash;
    @Builder.Default
    private InvitationStatus status = InvitationStatus.PENDING;
    @CreatedDate
    private Instant createdAt;
    @LastModifiedDate
    private Instant updatedAt;
    public void setEmail(String email) {
        this.email = email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }
}
