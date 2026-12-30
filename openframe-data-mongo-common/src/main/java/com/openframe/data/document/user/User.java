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
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Data
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "users")
public class User implements TenantScoped {
    @Id
    private String id;
    @Indexed
    private String tenantId;
    @Indexed
    private String email;
    private String firstName;
    private String lastName;
    @Builder.Default
    private List<UserRole> roles = new ArrayList<>();
    /**
     * The role and customers from RBAC; null keeps today's meaning: Admin or Owner (from {@code roles}) with
     * every customer.
     */
    private AccessAssignment access;
    /**
     * Indicates whether the user's email is verified.
     * For SSO users this is typically true on first login.
     */
    @Builder.Default
    private boolean emailVerified = false;
    @Indexed
    @Builder.Default
    private UserStatus status = UserStatus.ACTIVE;
    /**
     * CRM (HubSpot) contact sync flag. null/false means the user needs to be (re)synced to the CRM;
     * set to true by the sync job after a successful sync, and reset to false whenever the user
     * changes. New users start as null so they are picked up automatically.
     */
    private Boolean crmSynced;
    /**
     * Access tokens issued before this instant are rejected by the gateways, so a token that leaked
     * stops working before it expires. Whole seconds, because a token's {@code iat} has no finer precision.
     */
    private Instant tokensRevokedAt;
    @CreatedDate
    private LocalDateTime createdAt;
    @LastModifiedDate
    private LocalDateTime updatedAt;
    @Version
    private Long version;

    public void setEmail(String email) {
        this.email = email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    public String fullName() {
        String name = Stream.of(firstName, lastName)
                .filter(StringUtils::hasText)
                .collect(Collectors.joining(" "));
        return name.isEmpty() ? null : name;
    }

    public String nameOrEmail() {
        String name = fullName();
        return name == null ? email : name;
    }

    public List<String> effectiveRoles() {
        return access == null
                ? UserRole.effective(roles).stream().map(UserRole::name).toList()
                : List.of(access.getRoleId());
    }
}
