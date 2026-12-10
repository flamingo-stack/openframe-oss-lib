package com.openframe.data.document.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

// The restart the user of a device is asked for, from the first prompt until Windows needs no restart.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateRestartPrompt {

    // The command the first prompt came from: the prompts asked again carry it.
    private String requestId;

    // The restart at the deadline. Null = none is held: no deadline, or no delivery route reaches the device.
    private String deadlineRequestId;

    private Instant firstAskedAt;

    // Null = no deadline: the device restarts when its user does.
    private Instant deadlineAt;

    private int postponeCount;

    private Instant lastPostponedAt;

    // Null = no prompt is held for later: none was postponed, or the deadline comes first.
    private Instant askAgainAt;

    // The moment of the latest status applied: a status not newer than it is a duplicate or arrived late.
    private Instant lastStatusAt;
}
