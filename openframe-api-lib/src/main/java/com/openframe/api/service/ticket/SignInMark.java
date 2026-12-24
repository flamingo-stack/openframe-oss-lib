package com.openframe.api.service.ticket;

import com.openframe.api.service.ticket.spi.SignInRequirement;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class SignInMark {

    private final ObjectProvider<SignInRequirement> signInRequirement;

    public boolean isDueAt(String organizationId) {
        SignInRequirement requirement = signInRequirement.getIfAvailable();
        if (requirement == null) {
            return false;
        }
        try {
            return requirement.isRequiredAt(organizationId);
        } catch (RuntimeException failure) {
            log.error("Sign-in rules of customer {} not read, stored without the mark", organizationId, failure);
            return false;
        }
    }
}
