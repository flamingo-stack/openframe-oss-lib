package com.openframe.authz.security;

import tools.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class SsoCookieCodec {

    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();
    private static final String ALG = "HmacSHA256";
    private static final String DEFAULT_SECRET = "change-me-in-config";
    private static final int MIN_SECRET_BYTES = 32;

    private final ObjectMapper objectMapper;

    @Value("${openframe.sso.registration-cookie.secret:" + DEFAULT_SECRET + "}")
    private String hmacSecret;

    @Value("${openframe.security.strict-secrets.enabled:false}")
    private boolean strictSecrets;

    /** With strict secrets on, the service does not start on a missing, default or short HMAC secret. */
    @PostConstruct
    void requireRealSecret() {
        if (strictSecrets && !isRealSecret(hmacSecret)) {
            throw new IllegalStateException("openframe.sso.registration-cookie.secret must be a random value of at least "
                    + MIN_SECRET_BYTES + " bytes");
        }
    }

    /** The default is shorter than the minimum, so the length check refuses it too. */
    private static boolean isRealSecret(String secret) {
        return !secret.isBlank() && secret.getBytes(StandardCharsets.UTF_8).length >= MIN_SECRET_BYTES;
    }

    public String encode(SsoCookiePayload payload) {
        try {
            byte[] json = objectMapper.writeValueAsBytes(payload);
            String body = B64.encodeToString(json);
            String sig = sign(body);
            return body + "." + sig;
        } catch (Exception e) {
            throw new IllegalStateException("cookie_sign_failed", e);
        }
    }

    public String encodeInvite(SsoInviteCookiePayload payload) {
        return encode(payload);
    }

    public String encodeLogin(SsoLoginCookiePayload payload) {
        return encode(payload);
    }

    public Optional<SsoInviteCookiePayload> decodeInvite(String token) {
        return decode(token, SsoInviteCookiePayload.class);
    }

    public Optional<SsoLoginCookiePayload> decodeLogin(String token) {
        return decode(token, SsoLoginCookiePayload.class);
    }

    /**
     * The OAuth state of ANY flow cookie, without knowing which flow wrote it — every payload
     * shares the {@link SsoCookiePayload} shape, and Jackson ignores the flow-specific fields.
     * Signature and expiry are enforced exactly as in the typed decodes.
     */
    public Optional<String> decodeState(String token) {
        return decode(token, FlowStatePayload.class).map(FlowStatePayload::s);
    }

    private record FlowStatePayload(String s, long exp) implements SsoCookiePayload {
    }

    public <T extends SsoCookiePayload> Optional<T> decode(String token, Class<T> type) {
        try {
            if (token == null) {
                return Optional.empty();
            }
            int dot = token.indexOf('.');
            if (dot <= 0 || dot >= token.length() - 1) {
                return Optional.empty();
            }
            String body = token.substring(0, dot);
            String sig = token.substring(dot + 1);
            String expected = sign(body);
            if (!constantTimeEquals(sig, expected)) {
                return Optional.empty();
            }
            byte[] json = B64D.decode(body);
            T payload = objectMapper.readValue(json, type);
            long exp = payload.exp();
            if (exp > 0 && exp < Instant.now().getEpochSecond()) {
                return Optional.empty();
            }
            return Optional.of(payload);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private String sign(String body) throws Exception {
        Mac mac = Mac.getInstance(ALG);
        mac.init(new SecretKeySpec(hmacSecret.getBytes(StandardCharsets.UTF_8), ALG));
        byte[] raw = mac.doFinal(body.getBytes(StandardCharsets.UTF_8));
        return B64.encodeToString(raw);
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        if (a.length() != b.length()) return false;
        int result = 0;
        for (int i = 0; i < a.length(); i++) {
            result |= a.charAt(i) ^ b.charAt(i);
        }
        return result == 0;
    }
}

