package com.openframe.data.document.mdm;

import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * One per tenant: the organizations whose Windows PCs must encrypt. {@code generation} grows with every save and goes to
 * Fleet with the full set of hosts, so that Fleet refuses a set older than the one it applied. {@code appliedResync} is
 * the set Fleet last accepted from the scheduled resync and {@code refusedResync} the set it last refused for lifting
 * more than max-lift PCs; each is null until the first.
 */
@Document(collection = "windows_disk_encryption_settings")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WindowsDiskEncryptionSettings implements TenantScoped {

    @Id
    private String id;

    @Indexed(unique = true)
    private String tenantId;

    @Builder.Default
    private List<String> organizationIds = new ArrayList<>();

    private Instant updatedAt;

    private String updatedBy;

    private long generation;

    private Resync appliedResync;

    private Resync refusedResync;

    @Version
    private Long version;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Resync {

        private String hostIdsDigest;

        private long generation;

        private Instant at;
    }
}
