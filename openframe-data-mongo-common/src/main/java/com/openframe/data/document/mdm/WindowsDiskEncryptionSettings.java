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
 * One per tenant: the organizations whose Windows PCs must encrypt. {@code hostIdsSentToFleet} are the Fleet hosts that
 * Fleet may still require to encrypt; {@code savingUntil} tracks a save that is still being pushed to Fleet.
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

    @Builder.Default
    private List<Long> hostIdsSentToFleet = new ArrayList<>();

    private Instant updatedAt;

    private String updatedBy;

    private Instant savingUntil;

    @Version
    private Long version;
}
