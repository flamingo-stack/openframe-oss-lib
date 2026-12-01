package com.openframe.api.service;

import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.apikey.ApiKeyStatsMongoRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ApiKeyServiceTest {

    private static final String USER_ID = "user-1";

    @Mock private ApiKeyRepository apiKeyRepository;
    @Mock private ApiKeyStatsMongoRepository apiKeyStatsMongoRepository;
    @Mock private PasswordEncoder passwordEncoder;

    @Captor private ArgumentCaptor<Instant> updatedAtCaptor;

    @InjectMocks private ApiKeyService service;

    @Test
    void disableAllForUser_userWithKeys_disablesThemStampedNow() {
        // setup
        Instant before = Instant.now();
        when(apiKeyRepository.disableAllByUserId(eq(USER_ID), any(Instant.class))).thenReturn(2L);

        // execution
        service.disableAllForUser(USER_ID);

        // verifications
        verify(apiKeyRepository).disableAllByUserId(eq(USER_ID), updatedAtCaptor.capture());
        assertThat(updatedAtCaptor.getValue()).isAfterOrEqualTo(before);
    }

    @Test
    void disableAllForUser_userWithoutKeys_completesQuietly() {
        // setup
        when(apiKeyRepository.disableAllByUserId(eq(USER_ID), any(Instant.class))).thenReturn(0L);

        // execution
        service.disableAllForUser(USER_ID);

        // verifications
        verify(apiKeyRepository).disableAllByUserId(eq(USER_ID), any(Instant.class));
    }
}
