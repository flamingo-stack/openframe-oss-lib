package com.openframe.authz.service.sso;

import com.openframe.authz.dto.Touchpoint;
import com.openframe.core.exception.ConflictException;
import tools.jackson.databind.ObjectMapper;
import com.openframe.data.redis.OpenframeRedisKeyBuilder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Optional;

/**
 * Opaque handle for a mobile SSO signup: the auth sheet's cookies never reach the app's own
 * process, so the pending identity is parked here (server-side, Redis) and the app carries only
 * the random ticket id — it cannot read or alter the identity. Lifecycle mirrors the flow:
 * {@code create} at the callback, {@code peek} while the form is filled (retry-safe),
 * {@code bind} once the tenant is registered, {@code consume} exactly once at token minting.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SignupTicketService {

    private static final Duration TTL = Duration.ofMinutes(10);
    private static final String KEY_PREFIX = "sso:signup-ticket:";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final RedisTemplate<String, String> redisTemplate;
    private final OpenframeRedisKeyBuilder keyBuilder;
    private final ObjectMapper objectMapper;

    public record PendingSignup(String email,
                                String firstName,
                                String lastName,
                                String provider,
                                boolean emailVerified,
                                String subject,
                                String userId,
                                String tenantId,
                                Touchpoint attribution) {

        public boolean bound() {
            return userId != null && tenantId != null;
        }
    }

    public String create(String email, String firstName, String lastName, String provider,
                         boolean emailVerified, String subject, Touchpoint attribution) {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        write(ticket, new PendingSignup(email, firstName, lastName, provider, emailVerified, subject, null, null,
                attribution), TTL);
        return ticket;
    }

    public Optional<PendingSignup> peek(String ticket) {
        String json = redisTemplate.opsForValue().get(key(ticket));
        return decode(json);
    }

    /** Marks the ticket as belonging to a freshly registered user; keeps the remaining TTL. */
    public void bind(String ticket, String userId, String tenantId) {
        String k = key(ticket);
        Optional<PendingSignup> current = decode(redisTemplate.opsForValue().get(k));
        if (current.isEmpty()) {
            throw new ConflictException("Signup session expired. Please sign in again.");
        }
        PendingSignup p = current.get();
        Long remaining = redisTemplate.getExpire(k);
        Duration ttl = remaining != null && remaining > 0 ? Duration.ofSeconds(remaining) : TTL;
        write(ticket, new PendingSignup(p.email(), p.firstName(), p.lastName(), p.provider(),
                p.emailVerified(), p.subject(), userId, tenantId, p.attribution()), ttl);
    }

    /** Atomic single use — the token mint, and only it, calls this. */
    public Optional<PendingSignup> consume(String ticket) {
        String json = redisTemplate.opsForValue().getAndDelete(key(ticket));
        return decode(json);
    }

    private void write(String ticket, PendingSignup pendingSignup, Duration ttl) {
        try {
            redisTemplate.opsForValue().set(key(ticket), objectMapper.writeValueAsString(pendingSignup), ttl);
        } catch (Exception e) {
            throw new IllegalStateException("signup_ticket_write_failed", e);
        }
    }

    private Optional<PendingSignup> decode(String json) {
        if (json == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(json, PendingSignup.class));
        } catch (Exception e) {
            log.warn("Undecodable pending signup: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private String key(String ticket) {
        return keyBuilder.tenantKey(KEY_PREFIX + ticket);
    }
}
