package com.openframe.kafka.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Message model for machine events sent to Kafka.
 * This message is sent when changes occur in Machine, MachineTag, or Tag collections.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MachinePinotMessage implements KafkaMessage {

    private String tenantId;
    private String machineId;
    private String organizationId;
    private String deviceType;
    private String status;
    private String connectivity;
    private Long agentVersionKey;           // ClientVersionKey of the client version; null reads as the column default -1 (0 is never a real key)
    private String osType;
    private List<String> tags;              // tag key names for Pinot MV column
    private List<String> tagKeyValues;      // "key:value" pairs for Pinot indexing
    private List<String> directorySources;  // DirectorySource names for the Pinot MV column; [] when none
    private String directoryUserLink;       // DirectoryUserLink name; NONE when the machine has no link
    private String mdmStatus;
    private String diskEncryptionState;
    private long ingestionTime;
}
