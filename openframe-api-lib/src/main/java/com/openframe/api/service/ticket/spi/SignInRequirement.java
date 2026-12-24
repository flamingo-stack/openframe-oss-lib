package com.openframe.api.service.ticket.spi;

public interface SignInRequirement {

    boolean isRequiredAt(String organizationId);
}
