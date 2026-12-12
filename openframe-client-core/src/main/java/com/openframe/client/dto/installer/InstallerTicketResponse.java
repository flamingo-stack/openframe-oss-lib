package com.openframe.client.dto.installer;

public record InstallerTicketResponse(String ticket, String organizationId, String userId, String mspName) {
}
