package com.openframe.security.oauth.service.person;

import com.openframe.security.oauth.config.ConditionalOnPersonAuth;
import com.openframe.security.oauth.dto.person.PersonAuthenticatorSetUp;
import com.openframe.security.oauth.dto.person.PersonRecoveryCodes;
import com.openframe.security.oauth.dto.person.PersonSignInRequest;
import com.openframe.security.oauth.dto.person.PersonTokens;
import com.openframe.security.oauth.exception.person.PersonAuthRefusedException;
import com.openframe.security.oauth.headers.ForwardedHeadersContributor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Mono;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;

import java.net.URI;
import java.net.URLEncoder;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static com.openframe.core.constants.HttpHeaders.X_FORWARDED_HOST;
import static com.openframe.core.constants.PersonGrantNames.ADDRESS;
import static com.openframe.core.constants.PersonGrantNames.ATTEMPT_ID;
import static com.openframe.core.constants.PersonGrantNames.CLIENT_ACCOUNT_GRANT;
import static com.openframe.core.constants.PersonGrantNames.CLIENT_ACCOUNT_REFRESH_GRANT;
import static com.openframe.core.constants.PersonGrantNames.CODE;
import static com.openframe.core.constants.PersonGrantNames.CURRENT_PASSWORD;
import static com.openframe.core.constants.PersonGrantNames.MACHINE_ID;
import static com.openframe.core.constants.PersonGrantNames.NEW_PASSWORD;
import static com.openframe.core.constants.PersonGrantNames.PASSWORD;
import static com.openframe.core.constants.PersonGrantNames.PERSON_TOKEN;
import static com.openframe.security.oauth.exception.person.PersonAuthRefusal.UPSTREAM_FAILED;
import static com.openframe.security.oauth.exception.person.PersonAuthRefusal.UPSTREAM_UNREACHABLE;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.springframework.util.StringUtils.hasText;

@Slf4j
@Component
@ConditionalOnPersonAuth
public class PersonTokenClient {

    private static final String SIGN_IN = "sign-in";
    private static final String REFRESH = "refresh";
    private static final String SIGN_OUT = "sign-out";
    private static final String PASSWORD_CHANGE = "password change";
    private static final String SECOND_STEP_SIGN_IN = "second step sign-in";
    private static final String SET_UP_START = "app set-up";
    private static final String CHANGE_START = "app change";
    private static final String CHANGE_CONFIRMATION = "app change confirmation";
    private static final String RECOVERY_CODES_RENEWAL = "recovery codes renewal";
    private static final String TOKEN_URL = "%s/%s/oauth2/token";
    private static final String SIGN_OUT_URL = "%s/%s/oauth2/person/sign-out";
    private static final String PASSWORD_URL = "%s/%s/oauth2/person/password";
    private static final String SET_UP_START_URL = "%s/%s/oauth2/person/sign-in/second-step";
    private static final String CHANGE_START_URL = "%s/%s/oauth2/person/second-step";
    private static final String CHANGE_CONFIRMATION_URL = "%s/%s/oauth2/person/second-step/confirm";
    private static final String RECOVERY_CODES_URL = "%s/%s/oauth2/person/recovery-codes";
    private static final String GRANT_TYPE = "grant_type";
    private static final String REFRESH_TOKEN = "refresh_token";
    private static final String SECOND_STEP_NEEDED = "SECOND_STEP_NEEDED";
    private static final Set<String> NEEDS_SECOND_STEP = Set.of(SECOND_STEP_NEEDED, "SECOND_STEP_SETUP_NEEDED");
    private static final Set<String> CALLS_WITH_A_PASSWORD_PROOF =
            Set.of(PASSWORD_CHANGE, CHANGE_START, RECOVERY_CODES_RENEWAL);
    private static final String PASSWORD_REFUSAL_PREFIX = "PASSWORD_";
    private static final String ERROR = "error";
    private static final String ERROR_DESCRIPTION = "error_description";
    private static final String TOO_MANY_ATTEMPTS = "TOO_MANY_ATTEMPTS";
    private static final String NO_CODE = "none";
    private static final String NO_TEXT = "";
    private static final byte[] NO_BODY = new byte[0];
    private static final String BASIC = "Basic ";
    private static final String CREDENTIALS_SEPARATOR = ":";
    private static final Pattern ATTEMPT_ID_VALUE = Pattern.compile("[A-Za-z0-9_-]{1,128}");
    private static final Pattern PERSON_CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");
    private static final Pattern OAUTH_ERROR_CODE = Pattern.compile("[a-z0-9_]{1,40}");
    private static final ObjectMapper ANSWER_MAPPER = new JsonMapper();
    private static final List<MediaType> JSON_ONLY = List.of(MediaType.APPLICATION_JSON);

    private final WebClient.Builder webClientBuilder;
    private final ForwardedHeadersContributor forwardedHeadersContributor;
    private final String authServerUrl;
    private final String sharedHost;
    private final String gatewayClientBasic;

    public PersonTokenClient(WebClient.Builder webClientBuilder,
                             ForwardedHeadersContributor forwardedHeadersContributor,
                             @Value("${openframe.auth.server.url}") String authServerUrl,
                             @Value("${openframe.auth.server.authorize-url}") String authorizeUrl,
                             @Value("${openframe.gateway.oauth.client-id}") String clientId,
                             @Value("${openframe.gateway.oauth.client-secret}") String clientSecret) {
        this.webClientBuilder = webClientBuilder;
        this.forwardedHeadersContributor = forwardedHeadersContributor;
        this.authServerUrl = authServerUrl;
        this.sharedHost = authorityOf(authorizeUrl);
        this.gatewayClientBasic = basicOf(clientId, clientSecret);
    }

    public Mono<PersonTokens> signIn(CheckedDevice device, PersonSignInRequest credentials, ServerHttpRequest request) {
        String address = credentials.getAddress();
        String password = credentials.getPassword();
        String machineId = device.getMachineId();
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add(GRANT_TYPE, CLIENT_ACCOUNT_GRANT);
        form.add(ADDRESS, address);
        form.add(PASSWORD, password);
        form.add(MACHINE_ID, machineId);
        return redeem(SIGN_IN, device, form, request);
    }

    public Mono<PersonTokens> refresh(CheckedDevice device, String refreshToken, ServerHttpRequest request) {
        String machineId = device.getMachineId();
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add(GRANT_TYPE, CLIENT_ACCOUNT_REFRESH_GRANT);
        form.add(REFRESH_TOKEN, refreshToken);
        form.add(MACHINE_ID, machineId);
        return redeem(REFRESH, device, form, request);
    }

    public Mono<Void> signOut(CheckedDevice device, String refreshToken, ServerHttpRequest request) {
        String tenantId = device.getTenantId();
        String machineId = device.getMachineId();
        String signOutUrl = String.format(SIGN_OUT_URL, authServerUrl, tenantId);
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add(REFRESH_TOKEN, refreshToken);
        form.add(MACHINE_ID, machineId);
        return post(signOutUrl, form, request)
                .exchangeToMono(answer -> readDone(answer, SIGN_OUT, device))
                .doOnSuccess(done -> log.debug("Auth server ended the person session for tenant {} machine {}",
                        tenantId, machineId))
                .onErrorMap(WebClientRequestException.class, failure -> unreachable(SIGN_OUT, device, failure));
    }

    public Mono<Void> changePassword(CheckedDevice device, PersonPasswordChange change, ServerHttpRequest request) {
        String tenantId = device.getTenantId();
        String machineId = device.getMachineId();
        String personToken = change.getPersonToken();
        String currentPassword = change.getCurrentPassword();
        String newPassword = change.getNewPassword();
        String code = change.getCode();
        String sentCurrentPassword = orNoText(currentPassword);
        String sentNewPassword = orNoText(newPassword);
        String passwordUrl = String.format(PASSWORD_URL, authServerUrl, tenantId);
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add(PERSON_TOKEN, personToken);
        form.add(MACHINE_ID, machineId);
        if (hasText(code)) {
            form.add(CODE, code);
        } else {
            form.add(CURRENT_PASSWORD, sentCurrentPassword);
        }
        form.add(NEW_PASSWORD, sentNewPassword);
        return post(passwordUrl, form, request)
                .exchangeToMono(answer -> readDone(answer, PASSWORD_CHANGE, device))
                .doOnSuccess(done -> log.debug("Auth server changed the person password for tenant {} machine {}",
                        tenantId, machineId))
                .onErrorMap(WebClientRequestException.class, failure -> unreachable(PASSWORD_CHANGE, device, failure));
    }

    public Mono<PersonTokens> signInWithCode(CheckedDevice device, PersonCodeStep step, ServerHttpRequest request) {
        String attemptId = step.getAttemptId();
        String code = step.getCode();
        MultiValueMap<String, String> form = formOf(device);
        form.add(GRANT_TYPE, CLIENT_ACCOUNT_GRANT);
        form.add(ATTEMPT_ID, attemptId);
        form.add(CODE, code);
        return redeem(SECOND_STEP_SIGN_IN, device, form, request);
    }

    public Mono<PersonAuthenticatorSetUp> startSetUp(CheckedDevice device, String attemptId, ServerHttpRequest request) {
        MultiValueMap<String, String> form = formOf(device);
        form.add(ATTEMPT_ID, attemptId);
        return ask(SET_UP_START, SET_UP_START_URL, device, form, request, PersonSetUpAnswer.class)
                .filter(PersonTokenClient::holdsASecret)
                .map(PersonTokenClient::toSetUpOfTheSignIn)
                .switchIfEmpty(malformed(SET_UP_START, device));
    }

    public Mono<PersonAuthenticatorSetUp> openChange(CheckedDevice device, PersonProof proof, ServerHttpRequest request) {
        MultiValueMap<String, String> form = formOf(device, proof);
        return ask(CHANGE_START, CHANGE_START_URL, device, form, request, PersonSetUpAnswer.class)
                .filter(answer -> holdsASecret(answer) && isAttemptId(answer.getAttemptId()))
                .map(PersonTokenClient::toSetUp)
                .switchIfEmpty(malformed(CHANGE_START, device));
    }

    public Mono<PersonRecoveryCodes> confirmChange(CheckedDevice device, PersonCodeConfirmation confirmation,
                                                   ServerHttpRequest request) {
        String personToken = confirmation.getPersonToken();
        String attemptId = confirmation.getAttemptId();
        String code = confirmation.getCode();
        MultiValueMap<String, String> form = formOf(device);
        form.add(PERSON_TOKEN, personToken);
        form.add(ATTEMPT_ID, attemptId);
        form.add(CODE, code);
        return askForRecoveryCodes(CHANGE_CONFIRMATION, CHANGE_CONFIRMATION_URL, device, form, request);
    }

    public Mono<PersonRecoveryCodes> renewRecoveryCodes(CheckedDevice device, PersonProof proof,
                                                        ServerHttpRequest request) {
        MultiValueMap<String, String> form = formOf(device, proof);
        return askForRecoveryCodes(RECOVERY_CODES_RENEWAL, RECOVERY_CODES_URL, device, form, request);
    }

    private Mono<PersonRecoveryCodes> askForRecoveryCodes(String operation, String urlPattern, CheckedDevice device,
                                                          MultiValueMap<String, String> form, ServerHttpRequest request) {
        return ask(operation, urlPattern, device, form, request, PersonRecoveryCodesAnswer.class)
                .map(PersonTokenClient::codesOf)
                .filter(codes -> !codes.isEmpty())
                .map(PersonRecoveryCodes::new)
                .switchIfEmpty(malformed(operation, device));
    }

    private <T> Mono<T> ask(String operation, String urlPattern, CheckedDevice device,
                            MultiValueMap<String, String> form, ServerHttpRequest request, Class<T> answerType) {
        String tenantId = device.getTenantId();
        String url = String.format(urlPattern, authServerUrl, tenantId);
        return post(url, form, request)
                .exchangeToMono(answer -> readAnswer(answer, operation, device, answerType))
                .doOnNext(answer -> log.debug("Auth server answered person {} for tenant {} machine {}",
                        operation, tenantId, device.getMachineId()))
                .onErrorMap(WebClientRequestException.class, failure -> unreachable(operation, device, failure));
    }

    private <T> Mono<T> readAnswer(ClientResponse answer, String operation, CheckedDevice device, Class<T> answerType) {
        HttpStatusCode status = answer.statusCode();
        if (!status.is2xxSuccessful()) {
            return refuse(answer, operation, device);
        }
        return answer.bodyToMono(answerType).onErrorComplete();
    }

    private <T> Mono<T> malformed(String operation, CheckedDevice device) {
        return Mono.error(() -> malformedAnswer(operation, device));
    }

    private static MultiValueMap<String, String> formOf(CheckedDevice device) {
        String machineId = device.getMachineId();
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add(MACHINE_ID, machineId);
        return form;
    }

    private static MultiValueMap<String, String> formOf(CheckedDevice device, PersonProof proof) {
        String personToken = proof.getPersonToken();
        String currentPassword = proof.getCurrentPassword();
        String code = proof.getCode();
        MultiValueMap<String, String> form = formOf(device);
        form.add(PERSON_TOKEN, personToken);
        if (hasText(code)) {
            form.add(CODE, code);
        } else {
            form.add(CURRENT_PASSWORD, currentPassword);
        }
        return form;
    }

    private static boolean holdsASecret(PersonSetUpAnswer answer) {
        return hasText(answer.getSecret()) && hasText(answer.getOtpauthUri());
    }

    private static PersonAuthenticatorSetUp toSetUpOfTheSignIn(PersonSetUpAnswer answer) {
        String secret = answer.getSecret();
        String otpauthUri = answer.getOtpauthUri();
        return new PersonAuthenticatorSetUp(null, secret, otpauthUri);
    }

    private static PersonAuthenticatorSetUp toSetUp(PersonSetUpAnswer answer) {
        String attemptId = answer.getAttemptId();
        String secret = answer.getSecret();
        String otpauthUri = answer.getOtpauthUri();
        return new PersonAuthenticatorSetUp(attemptId, secret, otpauthUri);
    }

    private static List<String> codesOf(PersonRecoveryCodesAnswer answer) {
        List<String> codes = answer.getRecoveryCodes();
        return codes == null ? List.of() : codes;
    }

    private static boolean isAttemptId(String value) {
        return value != null && ATTEMPT_ID_VALUE.matcher(value).matches();
    }

    private Mono<PersonTokens> redeem(String operation, CheckedDevice device,
                                      MultiValueMap<String, String> form, ServerHttpRequest request) {
        String tenantId = device.getTenantId();
        String tokenUrl = String.format(TOKEN_URL, authServerUrl, tenantId);
        return post(tokenUrl, form, request)
                .exchangeToMono(answer -> readTokens(answer, operation, device))
                .doOnNext(tokens -> log.debug("Auth server redeemed person {} for tenant {} machine {}",
                        operation, tenantId, device.getMachineId()))
                .onErrorMap(WebClientRequestException.class, failure -> unreachable(operation, device, failure));
    }

    private WebClient.RequestHeadersSpec<?> post(String url, MultiValueMap<String, String> form, ServerHttpRequest request) {
        BodyInserters.FormInserter<String> body = BodyInserters.fromFormData(form);
        return webClientBuilder.build()
                .post()
                .uri(url)
                .headers(headers -> setHeaders(headers, request))
                .body(body);
    }

    private void setHeaders(HttpHeaders headers, ServerHttpRequest request) {
        forwardedHeadersContributor.contribute(headers, request);
        headers.set(X_FORWARDED_HOST, sharedHost);
        headers.set(HttpHeaders.AUTHORIZATION, gatewayClientBasic);
        headers.setAccept(JSON_ONLY);
    }

    private Mono<PersonTokens> readTokens(ClientResponse answer, String operation, CheckedDevice device) {
        HttpStatusCode status = answer.statusCode();
        if (!status.is2xxSuccessful()) {
            return refuse(answer, operation, device);
        }
        Mono<PersonTokens> malformed = Mono.error(() -> malformedTokens(operation, device));
        return answer.bodyToMono(PersonTokenAnswer.class)
                .filter(PersonTokenClient::isComplete)
                .map(PersonTokenClient::toPersonTokens)
                .onErrorResume(unreadable -> malformed)
                .switchIfEmpty(malformed);
    }

    private Mono<Void> readDone(ClientResponse answer, String operation, CheckedDevice device) {
        HttpStatusCode status = answer.statusCode();
        if (!status.is2xxSuccessful()) {
            return refuse(answer, operation, device);
        }
        return answer.releaseBody();
    }

    private <T> Mono<T> refuse(ClientResponse answer, String operation, CheckedDevice device) {
        HttpStatusCode status = answer.statusCode();
        if (!status.is4xxClientError()) {
            log.error("Auth server error during person {} for tenant {} machine {} ({})",
                    operation, device.getTenantId(), device.getMachineId(), status);
            Mono<T> failed = Mono.error(() -> PersonAuthRefusedException.of(UPSTREAM_FAILED));
            return answer.releaseBody().then(failed);
        }
        return answer.bodyToMono(byte[].class)
                .onErrorReturn(NO_BODY)
                .defaultIfEmpty(NO_BODY)
                .flatMap(body -> Mono.error(() -> classifyRefusal(operation, device, status, body)));
    }

    private PersonAuthRefusedException classifyRefusal(String operation, CheckedDevice device,
                                                       HttpStatusCode status, byte[] body) {
        JsonNode refusal = readJson(body);
        String code = refusal.path(ERROR).asString(NO_TEXT);
        if (!isPersonCode(code)) {
            String loggedCode = isOAuthErrorCode(code) ? code : NO_CODE;
            log.error("Auth server answered person {} for tenant {} machine {} with an unexpected refusal ({}): code={}",
                    operation, device.getTenantId(), device.getMachineId(), status, loggedCode);
            return PersonAuthRefusedException.of(UPSTREAM_FAILED);
        }
        log.info("Auth server refused person {} for tenant {} machine {} ({}): code={}",
                operation, device.getTenantId(), device.getMachineId(), status, code);
        if (isPasswordRefusal(code)) {
            return new PersonAuthRefusedException(HttpStatus.BAD_REQUEST, code);
        }
        if (NEEDS_SECOND_STEP.contains(code) && !isCodeAskedInTheWindow(operation, code)) {
            return secondStepNeeded(operation, device, code, refusal);
        }
        if (!TOO_MANY_ATTEMPTS.equals(code)) {
            return new PersonAuthRefusedException(HttpStatus.UNAUTHORIZED, code);
        }
        String description = refusal.path(ERROR_DESCRIPTION).asString(NO_TEXT);
        return tooManyAttempts(description);
    }

    private static boolean isCodeAskedInTheWindow(String operation, String code) {
        return SECOND_STEP_NEEDED.equals(code) && CALLS_WITH_A_PASSWORD_PROOF.contains(operation);
    }

    private static PersonAuthRefusedException secondStepNeeded(String operation, CheckedDevice device, String code,
                                                               JsonNode refusal) {
        JsonNode attempt = refusal.path(ATTEMPT_ID);
        String attemptId = attempt.isString() ? attempt.asString() : NO_TEXT;
        if (!isAttemptId(attemptId)) {
            log.error("Auth server asked person {} for tenant {} machine {} for a second step without a usable attempt",
                    operation, device.getTenantId(), device.getMachineId());
            return PersonAuthRefusedException.of(UPSTREAM_FAILED);
        }
        return PersonAuthRefusedException.atSecondStep(code, attemptId);
    }

    private static PersonAuthRefusedException tooManyAttempts(String lockEnd) {
        try {
            Instant end = Instant.parse(lockEnd);
            String until = end.toString();
            return new PersonAuthRefusedException(HttpStatus.TOO_MANY_REQUESTS, TOO_MANY_ATTEMPTS, until);
        } catch (DateTimeParseException unreadable) {
            return new PersonAuthRefusedException(HttpStatus.TOO_MANY_REQUESTS, TOO_MANY_ATTEMPTS);
        }
    }

    private PersonAuthRefusedException malformedTokens(String operation, CheckedDevice device) {
        log.error("Auth server answered person {} for tenant {} machine {} with a malformed token response",
                operation, device.getTenantId(), device.getMachineId());
        return PersonAuthRefusedException.of(UPSTREAM_FAILED);
    }

    private static PersonAuthRefusedException malformedAnswer(String operation, CheckedDevice device) {
        log.error("Auth server answered person {} for tenant {} machine {} with a malformed answer",
                operation, device.getTenantId(), device.getMachineId());
        return PersonAuthRefusedException.of(UPSTREAM_FAILED);
    }

    private PersonAuthRefusedException unreachable(String operation, CheckedDevice device, WebClientRequestException failure) {
        log.error("Auth server unreachable during person {} for tenant {} machine {}",
                operation, device.getTenantId(), device.getMachineId(), failure);
        return PersonAuthRefusedException.of(UPSTREAM_UNREACHABLE, failure);
    }

    private static boolean isComplete(PersonTokenAnswer tokens) {
        String personToken = tokens.getAccessToken();
        String refreshToken = tokens.getRefreshToken();
        Integer expiresIn = tokens.getExpiresIn();
        return hasText(personToken) && hasText(refreshToken) && expiresIn != null;
    }

    private static PersonTokens toPersonTokens(PersonTokenAnswer tokens) {
        String personToken = tokens.getAccessToken();
        String refreshToken = tokens.getRefreshToken();
        Integer expiresIn = tokens.getExpiresIn();
        List<String> recoveryCodes = tokens.getRecoveryCodes();
        return new PersonTokens(personToken, refreshToken, expiresIn, recoveryCodes);
    }

    private static boolean isPasswordRefusal(String code) {
        return code.startsWith(PASSWORD_REFUSAL_PREFIX);
    }

    private static String orNoText(String value) {
        return value == null ? NO_TEXT : value;
    }

    private static boolean isPersonCode(String code) {
        return PERSON_CODE.matcher(code).matches();
    }

    private static boolean isOAuthErrorCode(String code) {
        return OAUTH_ERROR_CODE.matcher(code).matches();
    }

    private static JsonNode readJson(byte[] body) {
        try {
            return ANSWER_MAPPER.readTree(body);
        } catch (JacksonException unreadable) {
            return MissingNode.getInstance();
        }
    }

    private static String authorityOf(String url) {
        URI uri = URI.create(url);
        return uri.getAuthority();
    }

    private static String basicOf(String clientId, String clientSecret) {
        String encodedId = URLEncoder.encode(clientId, UTF_8);
        String encodedSecret = URLEncoder.encode(clientSecret, UTF_8);
        String credentials = encodedId + CREDENTIALS_SEPARATOR + encodedSecret;
        byte[] credentialBytes = credentials.getBytes(UTF_8);
        return BASIC + Base64.getEncoder().encodeToString(credentialBytes);
    }
}
