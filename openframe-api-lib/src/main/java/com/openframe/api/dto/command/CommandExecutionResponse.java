package com.openframe.api.dto.command;

import com.openframe.data.document.rmm.script.ExecutionStatus;

/** The current status and available output of a tracked command on one device. */
public record CommandExecutionResponse(
        ExecutionStatus status,
        String stdout,
        String stderr,
        String error,
        Integer exitCode
) {}
