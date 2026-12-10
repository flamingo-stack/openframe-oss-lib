package com.openframe.data.document.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

// The restart the user of a device is asked for, from the first notice until Windows needs no restart.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateRestartNotice {

    // The command the first notice came from: the notices asked again and the restart at the deadline carry it.
    private String requestId;

    private Instant firstAskedAt;

    // Null = no deadline: the device restarts when its user does.
    private Instant deadlineAt;

    private int postponeCount;

    private Instant lastPostponedAt;

    // Null = no notice is held for later: none was postponed, or the deadline comes first.
    private Instant askAgainAt;

    // Null = the restart has not started.
    private Instant restartingAt;

    // The moment of the latest status applied: a status not newer than it is a duplicate or arrived late.
    private Instant lastStatusAt;
}
