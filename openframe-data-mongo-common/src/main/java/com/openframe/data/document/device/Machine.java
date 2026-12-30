package com.openframe.data.document.device;
import com.openframe.data.document.CustomerScoped;
import com.openframe.data.document.TenantScoped;
import com.openframe.data.document.packagesearch.PackageManagerState;
import com.openframe.data.document.packagesearch.PackageManagerType;
import com.openframe.data.document.rmm.script.OsType;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.util.StringUtils;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

@Data
@CustomerScoped
@Document(collection = "machines")
public class Machine implements TenantScoped {
    @Id
    private String id;
    @Indexed
    private String tenantId;
    @NotBlank
    @Indexed
    private String machineId;   // Same as in OAuthClient, used for authentication and as primary ID
    private String ip;
    private String macAddress;
    private String osUuid;
    private String agentVersion;
    // agentVersion as ClientVersionKey; null when the version is unknown or unparseable
    private Long agentVersionKey;
    @Indexed
    private DeviceStatus status;
    // connectivity, kept moving while status is frozen in PENDING_DELETION; null until the first heartbeat after this field appeared
    @Indexed
    private TelemetryStatus telemetryStatus;
    private Instant lastSeen;
    private Instant firstConnectedAt;
    /**
     * Device access tokens issued before this instant are rejected by the gateway; set when the
     * tenant is blocked, so its tokens stay dead after an unblock. Whole seconds, as JWT iat is.
     */
    private Instant tokensRevokedAt;
    @Indexed
    private String organizationId;
    private Instant organizationAssignedAt;
    private String userId;      // User who installed the agent; optional, absent for older registrations
    private String hostname;
    private String computerName;    // Fleet computer_name, filled where blank; not exposed in GraphQL
    private String displayName;
    private String nickname;
    private String serialNumber;
    private String manufacturer;
    private String model;
    private Instant fetchedLogKeyCreatedAt;
    private Instant hostFactsCheckedAt;   // last time the Fleet host facts backfill tried this machine; null = never
    @Indexed
    private DeviceType type;
    @Indexed
    private OsType osType;
    private String osVersion;
    private String osBuild;
    private Set<String> withheldToolAgents;
    private String timezone;
    private Map<PackageManagerType, PackageManagerState> packageManagers;
    private Map<PackageManagerType, MachinePackageManagerDetails> packageManagerDetails;
    private SecurityState securityState;
    private ComplianceState complianceState;
    private List<SecurityAlert> securityAlerts;
    private Instant lastSecurityScan;
    private Instant lastComplianceScan;
    private List<ComplianceRequirement> complianceRequirements;
    // Directory summary of the machine's linked directory records. Only an external directory integration writes it,
    // so it stays null in OSS, and GraphQL reads null as [] / NONE.
    private List<DirectorySource> directorySources;
    private DirectoryUserLink directoryUserLink;
    private List<String> directoryUserIds;      // directory account ids, the primary user first
    private String directoryUserName;           // display name of the user when PRIMARY
    @CreatedDate
    private Instant registeredAt;  // When device was first registered (replaces createdAt)
    @LastModifiedDate
    private Instant updatedAt;     // Last time device info was updated (replaces lastModifiedAt)
    private Instant stuckNotifiedAt; // When DEVICE_STUCK event was sent (null = not yet notified)
    private Instant pendingSince;    // When the device last entered PENDING: first registration or latest reinstall
    private String enrollmentId;
    private DeviceLock lock;
    private EnrolledVia enrolledVia;
    private DeviceWipe wipe;
    // Windows MDM enrollment as Fleet last reported it; null until the enrollment sync reads the PC
    private DeviceMdmEnrollment mdmEnrollment;
    private DeviceDiskEncryption diskEncryption;

    @Version
    private Long version;

    public String preferredName() {
        return MachineName.preferred(nickname, hostname);
    }

    public String deviceName() {
        return Stream.of(nickname, displayName, hostname).filter(StringUtils::hasText).findFirst().orElse(null);
    }

    public boolean isManagedWindows() {
        return DeviceStatus.CONNECTED.contains(this.getStatus()) && this.getOsType() == OsType.WINDOWS;
    }

    public boolean isMac() {
        return this.getOsType() == OsType.MAC_OS;
    }

    public boolean isManagedMac() {
        return DeviceStatus.CONNECTED.contains(this.getStatus()) && isMac();
    }

    public boolean hasMdmRecord() {
        return mdmEnrollment != null || lock != null || wipe != null;
    }

    public boolean isLockPending() {
        return lock != null && lock.isPending();
    }

    public boolean isLocked() {
        return lock != null && lock.isLocked();
    }

    public boolean isWipePending() {
        return wipe != null && wipe.isPending();
    }

    public boolean isWiped() {
        return wipe != null && wipe.isWiped();
    }

    public boolean hasPendingMdmAction() {
        return isLockPending() || isWipePending();
    }

    public boolean isMdmManaged() {
        return mdmEnrollment != null && mdmEnrollment.isManaged();
    }

    public boolean hasRecoveryKeyStored() {
        return diskEncryption != null && diskEncryption.isRecoveryKeyStored();
    }

    public boolean isBitLockerReportedOff() {
        return diskEncryption != null && Boolean.FALSE.equals(diskEncryption.getBitLockerOn());
    }
}
