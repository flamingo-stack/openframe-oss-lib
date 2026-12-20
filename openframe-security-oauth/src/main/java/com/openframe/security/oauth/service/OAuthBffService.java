package com.openframe.security.oauth.service;

import com.openframe.core.exception.BadRequestException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.nimbusds.jwt.JWTParser;
import com.openframe.core.exception.AuthFlowException;
import com.openframe.data.document.oauth.MongoOAuth2Authorization;
import com.openframe.data.repository.oauth.MongoOAuth2AuthorizationRepository;
import com.openframe.security.jwt.JwtService;
import com.openframe.security.oauth.dto.OAuthCallbackResult;
import com.openframe.security.oauth.dto.TokenResponse;
import com.openframe.security.oauth.exception.AppleNativeRegistrationRequiredException;
import com.openframe.security.oauth.exception.InvalidRefreshTokenException;
import com.openframe.security.oauth.exception.RefreshUpstreamException;
import com.openframe.security.oauth.headers.ForwardedHeadersContributor;
import com.openframe.security.oauth.service.redirect.RedirectTargetResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.net.URI;
import java.net.URLEncoder;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import static com.openframe.core.constants.HttpHeaders.ACCEPT;
import static com.openframe.core.exception.AuthErrorCode.SSO_SESSION_EXPIRED;
import static com.openframe.security.oauth.exception.RefreshUpstreamReason.CLIENT_REJECTED;
import static com.openframe.security.oauth.exception.RefreshUpstreamReason.UPSTREAM_ERROR;
import static com.openframe.security.oauth.exception.RefreshUpstreamReason.UPSTREAM_UNAVAILABLE;
import static com.openframe.security.pkce.PKCEUtils.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.time.Instant.now;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.util.StringUtils.hasText;

@RequiredArgsConstructor
@Slf4j
@Service
@ConditionalOnProperty(prefix = "openframe.gateway.oauth", name = "enable", havingValue = "true")
public class OAuthBffService {

    private final WebClient.Builder webClientBuilder;
    private final RedirectTargetResolver redirectTargetResolver;
    private final ForwardedHeadersContributor headersContributor;
    private final JwtService jwtService;
    private final MongoOAuth2AuthorizationRepository authorizationRepository;

    private static final String USER_ID_CLAIM = "userId";

    private static final String INVALID_CLIENT = "invalid_client";
    private static final Pattern OAUTH_ERROR_CODE = Pattern.compile("[a-z0-9_]{1,40}");
    private static final ObjectMapper ERROR_BODY_MAPPER = new JsonMapper();

    @Value("${openframe.auth.server.url}")
    private String authServerUrl;

    @Value("${openframe.auth.server.authorize-url}")
    private String authUrl;

    @Value("${openframe.gateway.oauth.client-id}")
    private String clientId;

    @Value("${openframe.gateway.oauth.client-secret}")
    private String clientSecret;

    @Value("${openframe.gateway.oauth.redirect-uri}")
    private String redirectUri;

    public Mono<AuthorizeData> buildAuthorizeRedirect(String tenantId,
                                                      String redirectTo,
                                                      String provider,
                                                      boolean authMobile,
                                                      ServerHttpRequest request) {
        String codeVerifier = generateCodeVerifier();
        String codeChallenge = generateCodeChallenge(codeVerifier);
        String state = generateState();

        String effectiveRedirect = resolveRedirectTarget(redirectTo, request);
        String carriedRedirect = isCarriableRedirect(effectiveRedirect) ? effectiveRedirect : null;

        String authorizeUrl = buildAuthorizeUrl(tenantId, codeChallenge, state, provider);
        return Mono.just(new AuthorizeData(authorizeUrl, state, codeVerifier, tenantId, carriedRedirect, authMobile));
    }

    public Mono<OAuthCallbackResult> handleCallback(String code,
                                                    String state,
                                                    ServerHttpRequest request) {
        OAuthSessionData sessionData = validateAndExtractCookieData(state, request)
                .orElse(null);
        if (sessionData == null) return Mono.error(new AuthFlowException(SSO_SESSION_EXPIRED, "Authentication session expired. Please try again."));
        return exchangeCodeForTokens(sessionData, code, request)
                .flatMap(tokens -> redirectTargetResolver
                        .resolve(sessionData.tenantId(), extractUserId(tokens), sessionData.redirectTo(), request)
                        .map(target -> new OAuthCallbackResult(sessionData.tenantId(), target, tokens, sessionData.authMobile()))
                );
    }

    /**
     * User id from the freshly issued access token, read from the {@code userId} claim set by the
     * authorization server's token customizer. Deliberately NOT {@code sub}: that carries the
     * principal name (the email), so using it here would silently never match a user id.
     * <p>
     * Parses the claims without verifying the signature: this token came straight from our own
     * back-channel call to the token endpoint, not from the browser, so there is no untrusted party
     * in the path. The value only selects a post-login redirect target.
     * <p>
     * Returns {@code null} if the token cannot be parsed or carries no such claim — the redirect
     * must still resolve, so this never fails the login.
     */
    private String extractUserId(TokenResponse tokens) {
        if (tokens == null || !hasText(tokens.access_token())) {
            return null;
        }
        try {
            return JWTParser.parse(tokens.access_token()).getJWTClaimsSet().getStringClaim(USER_ID_CLAIM);
        } catch (Exception e) {
            log.warn("Failed to parse access token to extract user id: {}", e.getMessage());
            return null;
        }
    }

    public Mono<TokenResponse> refreshTokensPublic(String tenantId, String refreshToken, ServerHttpRequest request) {
        return refreshTokens(tenantId, refreshToken, request);
    }

    /**
     * Best-effort refresh that does NOT require tenantId parameter.
     * If tenant cannot be resolved from MongoDB, returns Mono.empty().
     */
    public Mono<TokenResponse> refreshTokensByLookup(String refreshToken, ServerHttpRequest request) {
        if (!hasText(refreshToken)) {
            return Mono.empty();
        }

        return Mono.defer(() -> Mono.justOrEmpty(findAuthorizationByRefreshToken(refreshToken)))
                .subscribeOn(Schedulers.boundedElastic())
                .switchIfEmpty(Mono.fromRunnable(() -> log.warn("Refresh refused: unknown refresh token")))
                .flatMap(auth -> {
                    String tenantId = owningTenantId(auth);
                    if (!hasText(tenantId)) {
                        log.warn("Refresh refused: no tenant on authorization {}", auth.getId());
                        return Mono.empty();
                    }
                    return refreshTokensPublic(tenantId, refreshToken, request);
                });
    }

    /**
     * The tenant stored on the authorization, else the one in its saved authorize URI. Sessions minted
     * by the custom grants (signup-ticket, apple-native) never went through /authorize, so the stored
     * tenant is all they have; authorizations saved before it was stored still route by the URI.
     */
    private String owningTenantId(MongoOAuth2Authorization auth) {
        if (hasText(auth.getTenantId())) {
            return auth.getTenantId();
        }
        return extractTenantIdFromAuthorizationUri(auth.getArAuthorizationUri()).orElse(null);
    }

    /** A retired token resolves too: whether it is still inside its grace window is the auth server's call. */
    private Optional<MongoOAuth2Authorization> findAuthorizationByRefreshToken(String refreshToken) {
        return authorizationRepository.findByRefreshTokenValue(refreshToken)
                .or(() -> authorizationRepository.findByRetiredRefreshTokensValue(refreshToken));
    }

    private String buildAuthorizeUrl(String tenantId, String codeChallenge, String state, String provider) {
        String base = String.format(
                "%s/%s/oauth2/authorize?response_type=code&client_id=%s&code_challenge=%s&code_challenge_method=S256&redirect_uri=%s&scope=openid%%20profile%%20email%%20offline_access&state=%s",
                authUrl,
                tenantId,
                clientId,
                codeChallenge,
                urlEncode(redirectUri),
                state);
        if (StringUtils.hasText(provider)) {
            base = base + "&provider=" + provider;
        }
        return base;
    }

    private Optional<OAuthSessionData> validateAndExtractCookieData(String state, ServerHttpRequest request) {
        String cookieName = "of_oauth_" + state;
        var cookie = request.getCookies().getFirst(cookieName);
        if (cookie == null) return Optional.empty();
        try {
            var jwt = jwtService.decodeToken(cookie.getValue());
            String tokenState = (String) jwt.getClaims().get("s");
            if (tokenState == null || !tokenState.equals(state)) return Optional.empty();
            String codeVerifier = (String) jwt.getClaims().get("cv");
            String tenantId = (String) jwt.getClaims().get("tid");
            String redirectTo = (String) jwt.getClaims().get("rt");
            boolean authMobile = Boolean.TRUE.equals(jwt.getClaims().get("am"));
            if (codeVerifier == null || tenantId == null) return Optional.empty();
            return Optional.of(new OAuthSessionData(codeVerifier, tenantId, isCarriableRedirect(redirectTo) ? redirectTo : null, authMobile));
        } catch (Exception e) {
            log.warn("Failed to decode OAuth state cookie: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private Mono<TokenResponse> exchangeCodeForTokens(OAuthSessionData sessionData, String code, ServerHttpRequest request) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("code", code);
        form.add("code_verifier", sessionData.codeVerifier());
        form.add("redirect_uri", redirectUri);

        return webClientBuilder.build()
                .post()
                .uri(String.format("%s/%s/oauth2/token", authServerUrl, sessionData.tenantId()))
                .headers(h -> {
                    h.add(com.openframe.core.constants.HttpHeaders.AUTHORIZATION, basicAuth(clientId, clientSecret));
                    headersContributor.contribute(h, request);
                })
                .header(ACCEPT, "application/json")
                .body(BodyInserters.fromFormData(form))
                .retrieve()
                .onStatus(s -> s.is4xxClientError() || s.is5xxServerError(), resp ->
                        resp.bodyToMono(String.class).defaultIfEmpty("")
                                .flatMap(body -> Mono.error(new IllegalStateException("Authentication failed. Please try again.")))
                )
                .bodyToMono(TokenResponse.class);
    }

    /**
     * Native Sign in with Apple: forwards the iOS app's identity token + single-use authorization
     * code to the auth server's token endpoint under the apple-native grant, authenticated with
     * this gateway's client credentials. Tokens come back exactly like any other grant.
     */
    /**
     * Resolves the tenant for a native Apple identity via the authorization server's tenantless
     * discovery endpoint (the token is fully verified there — signature, audience, nonce). 404
     * means the identity has no account and the app should branch into registration.
     */
    public Mono<String> appleNativeDiscoverTenant(String identityToken, String nonce, ServerHttpRequest request) {
        Map<String, String> body = nonce != null && !nonce.isBlank()
                ? Map.of("identityToken", identityToken, "nonce", nonce)
                : Map.of("identityToken", identityToken);
        return webClientBuilder.build()
                .post()
                .uri(authServerUrl + "/oauth/apple/native/discover")
                .headers(h -> headersContributor.contribute(h, request))
                .bodyValue(body)
                .retrieve()
                .onStatus(st -> st.value() == 404, resp -> Mono.error(new AppleNativeRegistrationRequiredException()))
                .onStatus(st -> st.is4xxClientError() || st.is5xxServerError(), resp ->
                        resp.bodyToMono(String.class).defaultIfEmpty("")
                                .flatMap(b -> {
                                    log.warn("Apple native tenant discovery rejected ({}): {}", resp.statusCode(), b);
                                    return Mono.error(new IllegalStateException("Apple sign-in failed. Please try again."));
                                }))
                .bodyToMono(AppleNativeDiscoverResponse.class)
                .map(AppleNativeDiscoverResponse::tenantId);
    }

    public record AppleNativeDiscoverResponse(String tenantId) {}

    /**
     * Creates the tenant for a verified Apple identity (no account yet). The authorization code
     * is NOT spent here — the caller runs the regular exchange against the returned tenant right
     * after, which redeems it. 4xx bodies (domain taken, account exists) surface as
     * BadRequestException so the app sees the actual reason.
     */
    public Mono<String> appleNativeRegisterTenant(String identityToken, String nonce,
                                                  String tenantName, String tenantDomain,
                                                  String firstName, String lastName,
                                                  ServerHttpRequest request) {
        Map<String, String> body = new HashMap<>();
        body.put("identityToken", identityToken);
        if (hasText(nonce)) body.put("nonce", nonce);
        body.put("tenantName", tenantName);
        body.put("tenantDomain", tenantDomain);
        if (hasText(firstName)) body.put("firstName", firstName);
        if (hasText(lastName)) body.put("lastName", lastName);
        return webClientBuilder.build()
                .post()
                .uri(authServerUrl + "/oauth/apple/native/register")
                .headers(h -> headersContributor.contribute(h, request))
                .bodyValue(body)
                .retrieve()
                .onStatus(HttpStatusCode::is4xxClientError, resp ->
                        resp.bodyToMono(String.class).defaultIfEmpty("Registration failed. Please try again.")
                                .flatMap(b -> {
                                    log.warn("Apple native registration rejected ({}): {}", resp.statusCode(), b);
                                    return Mono.error(new BadRequestException(extractErrorMessage(b)));
                                }))
                .bodyToMono(AppleNativeDiscoverResponse.class)
                .map(AppleNativeDiscoverResponse::tenantId);
    }

    private static String extractErrorMessage(String body) {
        try {
            var node = ERROR_BODY_MAPPER.readTree(body);
            for (String field : new String[]{"message", "error", "detail"}) {
                if (node.hasNonNull(field)) return node.get(field).asString();
            }
        } catch (Exception ignored) {
        }
        return "Registration failed. Please try again.";
    }


    /**
     * Finishes a mobile SSO signup: registers the tenant on the auth server for the identity the
     * ticket names, then redeems the ticket at the token endpoint (signup-ticket grant) for the
     * new user's tokens. 4xx bodies from registration (domain taken, expired ticket) surface as
     * BadRequestException so the app sees the actual reason.
     */
    public Mono<TokenResponse> completeSignupTicket(String ticket,
                                                    String tenantName,
                                                    String tenantDomain,
                                                    Map<String, Object> attribution,
                                                    ServerHttpRequest request) {
        Map<String, Object> body = new HashMap<>();
        body.put("ticket", ticket);
        body.put("tenantName", tenantName);
        body.put("tenantDomain", tenantDomain);
        if (attribution != null && !attribution.isEmpty()) {
            body.put("attribution", attribution);
        }
        return webClientBuilder.build()
                .post()
                .uri(authServerUrl + "/oauth/login/sso/complete")
                .headers(h -> headersContributor.contribute(h, request))
                .bodyValue(body)
                .retrieve()
                .onStatus(HttpStatusCode::isError, resp ->
                        resp.bodyToMono(String.class).defaultIfEmpty("")
                                .flatMap(b -> {
                                    log.warn("Signup ticket completion rejected ({}): {}", resp.statusCode(), b);
                                    return Mono.error(new BadRequestException(extractErrorMessage(b)));
                                }))
                .bodyToMono(SignupTicketCompleteResponse.class)
                .flatMap(completed -> mintWithSignupTicket(completed.tenantId(), ticket, request));
    }

    public record SignupTicketCompleteResponse(String tenantId) {}

    private Mono<TokenResponse> mintWithSignupTicket(String tenantId, String ticket, ServerHttpRequest request) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "urn:openframe:params:oauth:grant-type:signup-ticket");
        form.add("ticket", ticket);
        return webClientBuilder.build()
                .post()
                .uri(String.format("%s/%s/oauth2/token", authServerUrl, tenantId))
                .headers(h -> {
                    h.add(com.openframe.core.constants.HttpHeaders.AUTHORIZATION, basicAuth(clientId, clientSecret));
                    headersContributor.contribute(h, request);
                })
                .header(ACCEPT, "application/json")
                .body(BodyInserters.fromFormData(form))
                .retrieve()
                .onStatus(st -> st.is4xxClientError() || st.is5xxServerError(), resp ->
                        resp.bodyToMono(String.class).defaultIfEmpty("")
                                .flatMap(b -> {
                                    log.warn("Signup ticket mint rejected for tenant {} ({}): {}", tenantId, resp.statusCode(), b);
                                    return Mono.error(new IllegalStateException("Sign-up failed. Please try again."));
                                }))
                .bodyToMono(TokenResponse.class);
    }

    public Mono<TokenResponse> appleNativeExchange(String tenantId,
                                                   String identityToken,
                                                   String authorizationCode,
                                                   String nonce,
                                                   String firstName,
                                                   String lastName,
                                                   ServerHttpRequest request) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "urn:openframe:params:oauth:grant-type:apple-native");
        form.add("identity_token", identityToken);
        form.add("authorization_code", authorizationCode);
        if (nonce != null && !nonce.isBlank()) form.add("nonce", nonce);
        if (firstName != null && !firstName.isBlank()) form.add("first_name", firstName);
        if (lastName != null && !lastName.isBlank()) form.add("last_name", lastName);

        return webClientBuilder.build()
                .post()
                .uri(String.format("%s/%s/oauth2/token", authServerUrl, tenantId))
                .headers(h -> {
                    h.add(com.openframe.core.constants.HttpHeaders.AUTHORIZATION, basicAuth(clientId, clientSecret));
                    headersContributor.contribute(h, request);
                })
                .header(ACCEPT, "application/json")
                .body(BodyInserters.fromFormData(form))
                .retrieve()
                .onStatus(st -> st.is4xxClientError() || st.is5xxServerError(), resp ->
                        resp.bodyToMono(String.class).defaultIfEmpty("")
                                .flatMap(body -> {
                                    log.warn("Apple native exchange rejected for tenant {} ({}): {}",
                                            tenantId, resp.statusCode(), body);
                                    return Mono.error(new IllegalStateException("Apple sign-in failed. Please try again."));
                                })
                )
                .bodyToMono(TokenResponse.class);
    }

    private Mono<TokenResponse> refreshTokens(String tenantId, String refreshToken, ServerHttpRequest request) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "refresh_token");
        form.add("refresh_token", refreshToken);

        return webClientBuilder.build()
                .post()
                .uri(String.format("%s/%s/oauth2/token", authServerUrl, tenantId))
                .headers(h -> {
                    h.add(com.openframe.core.constants.HttpHeaders.AUTHORIZATION, basicAuth(clientId, clientSecret));
                    headersContributor.contribute(h, request);
                })
                .header(ACCEPT, "application/json")
                .body(BodyInserters.fromFormData(form))
                .retrieve()
                .onStatus(HttpStatusCode::is4xxClientError, resp ->
                        resp.bodyToMono(String.class).defaultIfEmpty("")
                                .flatMap(body -> {
                                    RuntimeException refusal = classifyRefusedRefresh(tenantId, resp.statusCode(), body);
                                    return Mono.error(refusal);
                                })
                )
                .onStatus(HttpStatusCode::is5xxServerError, resp -> {
                    log.error("Auth server error during refresh for tenant {} ({})", tenantId, resp.statusCode());
                    Mono<Throwable> failure = Mono.error(new RefreshUpstreamException(UPSTREAM_ERROR));
                    return resp.releaseBody().then(failure);
                })
                .bodyToMono(TokenResponse.class)
                .onErrorMap(WebClientRequestException.class, e -> upstreamUnavailable(tenantId, e));
    }

    private RuntimeException classifyRefusedRefresh(String tenantId, HttpStatusCode status, String body) {
        String oauthError = extractOAuthErrorCode(body);
        if (INVALID_CLIENT.equals(oauthError)) {
            log.error("Auth server rejected the gateway client credentials on refresh for tenant {} ({}): error={}",
                    tenantId, status, oauthError);
            return new RefreshUpstreamException(CLIENT_REJECTED);
        }
        String loggedError = oauthError == null ? "none" : oauthError;
        log.warn("Auth server refused refresh for tenant {} ({}): error={}", tenantId, status, loggedError);
        return new InvalidRefreshTokenException();
    }

    private RefreshUpstreamException upstreamUnavailable(String tenantId, WebClientRequestException cause) {
        log.error("Auth server unreachable during refresh for tenant {}: {}", tenantId, cause.getMessage());
        return new RefreshUpstreamException(UPSTREAM_UNAVAILABLE, cause);
    }

    private String extractOAuthErrorCode(String body) {
        try {
            String error = ERROR_BODY_MAPPER.readTree(body).path("error").asString(null);
            return error != null && OAUTH_ERROR_CODE.matcher(error).matches() ? error : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * RFC 6749 §2.3.1: client id and secret are form-urlencoded before Base64, and the authorization
     * server decodes them. Sent raw, a '+' in the secret arrives as a space and every token request
     * fails with invalid_client.
     */
    private String basicAuth(String clientId, String clientSecret) {
        String raw = URLEncoder.encode(clientId, UTF_8) + ":" + URLEncoder.encode(clientSecret, UTF_8);
        return "Basic " + Base64.getEncoder().encodeToString(raw.getBytes(UTF_8));
    }

    private static final Pattern ABSOLUTE_URI =
            Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.\\-]*://.+");

    private static boolean isAbsoluteUrl(String url) {
        return url != null && ABSOLUTE_URI.matcher(url).matches();
    }

    /**
     * What may travel in the state cookie's {@code rt} claim: an absolute URL, or a same-site
     * relative path. A path can never redirect off-site, so it needs no allow-listing — but only a
     * single leading slash counts: {@code //host} (and the {@code /\} variant some browsers accept)
     * is scheme-relative and would leave the site. The {@link RedirectTargetResolver} decides what
     * the value ultimately means — the SaaS resolver resolves relative paths against the tenant's
     * own domain and still allow-lists absolute targets.
     */
    private static boolean isCarriableRedirect(String url) {
        return isAbsoluteUrl(url) || RedirectTargetResolver.isSafeRelativePath(url);
    }

    private record OAuthSessionData(String codeVerifier, String tenantId, String redirectTo, boolean authMobile) {
    }

    private String resolveRedirectTarget(String redirectTo, ServerHttpRequest request) {
        String effectiveRedirect = redirectTo;
        if (!hasText(effectiveRedirect)) {
            String referer = request.getHeaders().getFirst(HttpHeaders.REFERER);
            if (hasText(referer)) {
                effectiveRedirect = referer;
            }
        }
        return effectiveRedirect;
    }

    public Mono<Void> revokeRefreshToken(String tenantId, String refreshToken, ServerHttpRequest request) {
        if (!hasText(refreshToken)) {
            return Mono.empty();
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("token", refreshToken);
        form.add("token_type_hint", "refresh_token");

        return webClientBuilder.build()
                .post()
                .uri(String.format("%s/%s/oauth2/revoke", authServerUrl, tenantId))
                .header(AUTHORIZATION, basicAuth(clientId, clientSecret))
                .headers(h -> headersContributor.contribute(h, request))
                .body(BodyInserters.fromFormData(form))
                .retrieve()
                .bodyToMono(Void.class)
                .onErrorResume(e -> Mono.empty());
    }

    /**
     * Best-effort revoke that does NOT require tenantId parameter.
     *
     * Looks up the OAuth2 authorization by refresh token in MongoDB and extracts the tenant id from the saved
     * authorizationUri (e.g. ".../{tenantId}/oauth2/authorize"). If lookup/parsing fails, it becomes a no-op.
     */
    public Mono<Void> revokeRefreshTokenByLookup(String refreshToken, ServerHttpRequest request) {
        if (!hasText(refreshToken)) {
            return Mono.empty();
        }

        return Mono.defer(() -> Mono.justOrEmpty(findAuthorizationByRefreshToken(refreshToken)))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(auth -> {
                    String tenantId = owningTenantId(auth);
                    if (!hasText(tenantId)) return Mono.empty();
                    return revokeRefreshToken(tenantId, refreshToken, request);
                })
                .onErrorResume(e -> Mono.empty());
    }

    private Optional<String> extractTenantIdFromAuthorizationUri(String authorizationUri) {
        if (!hasText(authorizationUri)) {
            return Optional.empty();
        }
        try {
            URI uri = URI.create(authorizationUri);
            String path = uri.getPath();
            if (!hasText(path)) {
                return Optional.empty();
            }
            // - "/sas/{tenantId}/oauth2/authorize"
            String[] parts = path.split("/");
            // parts[0] = "" because path starts with "/"
            if (parts.length >= 3 && "sas".equals(parts[1]) && hasText(parts[2])) return Optional.of(parts[2]);
            if (parts.length >= 2 && hasText(parts[1])) return Optional.of(parts[1]); // fallback for older "/{tenantId}/..."
            return Optional.empty();
        } catch (Exception e) {
            log.warn("Incorrect authorizationUri format: {}", authorizationUri, e);
            return Optional.empty();
        }
    }

    public record AuthorizeData(String authorizeUrl, String state, String codeVerifier, String tenantId, String redirectTo, boolean authMobile) {}

    public String buildStateJwt(AuthorizeData data, int ttlSeconds) {
        var builder = JwtClaimsSet.builder()
                .subject("oauth_state")
                .claim("s", data.state())
                .claim("cv", data.codeVerifier())
                .claim("tid", data.tenantId())
                .issuedAt(now())
                .expiresAt(now().plusSeconds(ttlSeconds));
        if (data.redirectTo() != null) {
            builder.claim("rt", data.redirectTo());
        }
        if (data.authMobile()) {
            builder.claim("am", true);
        }
        var claims = builder.build();
        return jwtService.generateToken(claims);
    }

}


