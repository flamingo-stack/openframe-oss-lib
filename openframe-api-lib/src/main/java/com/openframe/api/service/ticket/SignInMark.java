package com.openframe.api.service.ticket;

import com.openframe.api.service.ticket.spi.SignInRequirement;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SignInMark {

    private final ObjectProvider<SignInRequirement> signInRequirement;

    public boolean isDueAt(String organizationId) {
        throw new UnsupportedOperationException("not built yet");
    }
}
