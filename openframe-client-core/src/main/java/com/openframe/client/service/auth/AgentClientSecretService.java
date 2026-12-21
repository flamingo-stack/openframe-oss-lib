package com.openframe.client.service.auth;

import com.openframe.client.exception.InvalidClientSecretException;
import com.openframe.client.service.validator.ClientSecretValidator;
import com.openframe.core.exception.UnauthorizedException;
import com.openframe.data.document.audit.AuditVia;
import com.openframe.data.document.oauth.OAuthClient;
import com.openframe.data.repository.oauth.OAuthClientRepository;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static com.openframe.core.exception.ErrorCode.CLIENT_SECRET_INVALID;
import static org.springframework.util.StringUtils.hasText;

@Slf4j
@Service
@RequiredArgsConstructor
public class AgentClientSecretService {

    static final String DEVICE_TOKEN_REQUIRED = "A device access token is required";

    private final OAuthClientRepository clientRepository;
    private final PasswordEncoder passwordEncoder;
    private final ClientSecretValidator clientSecretValidator;
    private final AgentAudit agentAudit;
    private Clock clock = Clock.systemUTC();

    public void replace(Jwt token, String currentSecret, String newSecret) {
        String machineId = machineIdOf(token);
        OAuthClient client = clientOf(machineId);
        if (isStoredSecret(client, newSecret)) {
            log.info("Client secret of machine {} is already the requested one", machineId);
            return;
        }
        clientSecretValidator.validate(client, currentSecret, AuditVia.SECRET_REPLACE);
        agentAudit.replaceClientSecret(machineId, () -> store(client, newSecret));
    }

    private static Instant cutoffAt(Instant replacedAt) {
        Instant wholeSecond = replacedAt.truncatedTo(ChronoUnit.SECONDS);
        if (wholeSecond.equals(replacedAt)) {
            return replacedAt;
        }
        return wholeSecond.plusSeconds(1);
    }

    private static String machineIdOf(Jwt token) {
        if (token == null) {
            throw new UnauthorizedException(DEVICE_TOKEN_REQUIRED);
        }
        AuthPrincipal principal = AuthPrincipal.fromJwt(token);
        String machineId = principal.getMachineId();
        if (principal.getActorType() != ActorType.AGENT || !hasText(machineId)) {
            throw new UnauthorizedException(DEVICE_TOKEN_REQUIRED);
        }
        return machineId;
    }

    private OAuthClient clientOf(String machineId) {
        return clientRepository.findByMachineId(machineId)
                .orElseThrow(() -> {
                    log.warn("Client secret replacement requested for unknown machine {}", machineId);
                    return new InvalidClientSecretException(CLIENT_SECRET_INVALID, "Invalid client secret");
                });
    }

    private boolean isStoredSecret(OAuthClient client, String secret) {
        String storedSecret = client.getClientSecret();
        return hasText(storedSecret) && passwordEncoder.matches(secret, storedSecret);
    }

    private void store(OAuthClient client, String newSecret) {
        Instant now = clock.instant();
        Instant cutoff = cutoffAt(now);
        String encodedSecret = passwordEncoder.encode(newSecret);
        client.setClientSecret(encodedSecret);
        client.setRefreshTokensNotBefore(cutoff);
        clientRepository.save(client);
        log.info("Replaced client secret of machine {}, refresh tokens issued before {} refused",
                client.getMachineId(), cutoff);
    }
}
