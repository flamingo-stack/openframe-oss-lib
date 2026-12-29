package com.openframe.api.controller;

import java.util.Optional;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.api.service.user.InvitationService;
import com.openframe.api.service.access.UserAccessService;
import com.openframe.api.service.access.RolesFeature;
import com.openframe.api.service.access.RoleService;
import com.openframe.api.service.access.AccessSettingsService;
import com.openframe.api.security.GrantRules;
import com.openframe.api.mapper.GraphQLAccessMapper;
import com.openframe.api.datafetcher.mdm.DeviceWipeDataFetcher;
import com.openframe.api.datafetcher.mdm.LockScreenMessageDataFetcher;
import com.openframe.api.datafetcher.mdm.MacEnrollmentDataFetcher;
import com.openframe.api.datafetcher.mdm.MacWipeDataFetcher;
import com.openframe.api.dto.CreateApiKeyRequest;
import com.openframe.api.dto.SSOConfigRequest;
import com.openframe.api.dto.UpdateApiKeyRequest;
import com.openframe.api.dto.device.mdm.WipeMacDeviceInput;
import com.openframe.api.dto.device.mdm.WipeWindowsDeviceInput;
import com.openframe.api.security.ApiKeyAccess;
import com.openframe.api.service.ApiKeyService;
import com.openframe.api.service.ApiServiceAudit;
import com.openframe.api.service.SSOConfigService;
import com.openframe.api.service.SSOConfigService.SavedConfig;
import com.openframe.api.service.SSODomainVerificationService;
import com.openframe.api.service.mdm.DeviceWipeService;
import com.openframe.api.service.mdm.LockScreenMessageService;
import com.openframe.api.service.mdm.MacEnrollmentLinkService;
import com.openframe.audit.AuditRecorder;
import com.openframe.audit.AuditedMethodRunner;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.security.access.AccessSecurityConfiguration;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.mockito.ArgumentMatchers.anyString;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest(
        classes = AdminEndpointsSecurityTest.AdminEndpointsApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"openframe.fe-feature-flag.windows-mdm-profiles=true",
                "openframe.fe-feature-flag.mac-mdm=true"})
class AdminEndpointsSecurityTest {

    private static final String KEY_ID = "key-1";
    private static final String PROVIDER = "google";
    private static final SavedConfig SAVED_CONFIG = new SavedConfig(null, false);
    private static final AuthPrincipal PRINCIPAL = AuthPrincipal.builder()
            .id("caller-1")
            .actorType(ActorType.ADMIN)
            .build();

    @MockitoBean private ApiKeyService apiKeyService;
    @MockitoBean private SSOConfigService ssoConfigService;
    @MockitoBean private SSODomainVerificationService ssoDomainVerificationService;
    @MockitoBean private AuditedMethodRunner auditedMethodRunner;
    @MockitoBean private AuditRecorder auditRecorder;
    @MockitoBean private DeviceWipeService deviceWipeService;
    @MockitoBean private MacEnrollmentLinkService macEnrollmentLinkService;
    @MockitoBean private ApiKeyRepository apiKeyRepository;
    @MockitoBean private RoleService roleService;
    @MockitoBean private InvitationService invitationService;
    @MockitoBean private RolesFeature rolesFeature;
    @MockitoBean private AccessSettingsService accessSettingsService;
    @MockitoBean private UserAccessService userAccessService;
    @MockitoBean private GraphQLAccessMapper accessMapper;
    @MockitoBean private LockScreenMessageService lockScreenMessageService;

    @Autowired private ApplicationContext context;

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @MethodSource("adminEndpoints")
    void adminEndpoint_adminCaller_isAllowed(Consumer<ApplicationContext> endpoint) {
        // setup
        signIn(List.of("ADMIN"));
        when(ssoConfigService.upsertConfig(eq(PROVIDER), any())).thenReturn(SAVED_CONFIG);
        ownsEveryKeyAskedFor();

        // execution
        Throwable thrown = catchThrowable(() -> endpoint.accept(context));

        // verifications
        assertThat(thrown).isNull();
    }

    @ParameterizedTest
    @MethodSource("adminEndpoints")
    void adminEndpoint_ownerCaller_isAllowed(Consumer<ApplicationContext> endpoint) {
        // setup
        signIn(List.of("OWNER"));
        when(ssoConfigService.upsertConfig(eq(PROVIDER), any())).thenReturn(SAVED_CONFIG);
        ownsEveryKeyAskedFor();

        // execution
        Throwable thrown = catchThrowable(() -> endpoint.accept(context));

        // verifications
        assertThat(thrown).isNull();
    }

    /** The key operations work on the caller's own keys only: every key id asked for is the caller's here. */
    private void ownsEveryKeyAskedFor() {
        when(apiKeyRepository.findByIdAndUserId(anyString(), anyString())).thenReturn(Optional.of(new ApiKey()));
    }

    @ParameterizedTest
    @MethodSource("adminEndpoints")
    void adminEndpoint_callerWithoutRole_accessDeniedAndServiceUntouched(Consumer<ApplicationContext> endpoint) {
        // setup
        signIn(List.of());

        // execution
        Throwable thrown = catchThrowable(() -> endpoint.accept(context));

        // verifications
        assertThat(thrown)
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Access Denied");
        verifyNoInteractions(apiKeyService, ssoConfigService, auditedMethodRunner, deviceWipeService,
                lockScreenMessageService);
    }

    @ParameterizedTest
    @MethodSource("oneKeyEndpoints")
    void apiKeyOfSomeoneElse_evenForAnAdminWithApiKeysManage_accessDeniedAndServiceUntouched(
            Consumer<ApplicationContext> endpoint) {
        // setup
        signIn(List.of("ADMIN"));
        when(apiKeyRepository.findByIdAndUserId(anyString(), anyString())).thenReturn(Optional.empty());

        // execution
        Throwable thrown = catchThrowable(() -> endpoint.accept(context));

        // verifications
        assertThat(thrown).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(apiKeyService);
    }

    /** The operations on one key, which work on the caller's own keys only, Manage included. */
    private static Stream<Named<Consumer<ApplicationContext>>> oneKeyEndpoints() {
        UpdateApiKeyRequest updateRequest = UpdateApiKeyRequest.builder().name("CI pipeline").build();
        return Stream.of(
                apiKeys("GET /api-keys/{id}", c -> c.getApiKey(KEY_ID, PRINCIPAL)),
                apiKeys("PUT /api-keys/{id}", c -> c.updateApiKey(KEY_ID, updateRequest, PRINCIPAL)),
                apiKeys("DELETE /api-keys/{id}", c -> c.deleteApiKey(KEY_ID, PRINCIPAL)),
                apiKeys("POST /api-keys/{id}/regenerate", c -> c.regenerateApiKey(KEY_ID, null, PRINCIPAL)));
    }

    private static void signIn(List<String> roles) {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject("caller-1")
                .claim("roles", roles)
                .build();
        String[] authorities = roles.toArray(String[]::new);
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList(authorities)));
    }

    private static Stream<Named<Consumer<ApplicationContext>>> adminEndpoints() {
        CreateApiKeyRequest createRequest = CreateApiKeyRequest.builder().name("CI pipeline").build();
        UpdateApiKeyRequest updateRequest = UpdateApiKeyRequest.builder().name("CI pipeline").build();
        SSOConfigRequest ssoRequest = new SSOConfigRequest();
        WipeWindowsDeviceInput wipeInput = WipeWindowsDeviceInput.builder().machineId("machine-1").build();
        WipeMacDeviceInput macWipeInput = WipeMacDeviceInput.builder().machineId("machine-1").build();
        return Stream.of(
                apiKeys("GET /api-keys", c -> c.getApiKeys(PRINCIPAL)),
                apiKeys("POST /api-keys", c -> c.createApiKey(createRequest, PRINCIPAL)),
                apiKeys("GET /api-keys/{id}", c -> c.getApiKey(KEY_ID, PRINCIPAL)),
                apiKeys("PUT /api-keys/{id}", c -> c.updateApiKey(KEY_ID, updateRequest, PRINCIPAL)),
                apiKeys("DELETE /api-keys/{id}", c -> c.deleteApiKey(KEY_ID, PRINCIPAL)),
                apiKeys("POST /api-keys/{id}/regenerate", c -> c.regenerateApiKey(KEY_ID, null, PRINCIPAL)),
                sso("GET /sso/providers", SSOConfigController::getEnabledProviders),
                sso("GET /sso/providers/available", SSOConfigController::getAvailableProviders),
                sso("GET /sso/{provider}", c -> c.getConfig(PROVIDER)),
                sso("POST /sso/{provider}", c -> c.saveConfig(PROVIDER, ssoRequest)),
                sso("PUT /sso/{provider}", c -> c.updateConfig(PROVIDER, ssoRequest)),
                sso("PATCH /sso/{provider}/toggle", c -> c.toggleEnabled(PROVIDER, true)),
                sso("DELETE /sso/{provider}", c -> c.deleteConfig(PROVIDER)),
                Named.of("mutation wipeWindowsDevice",
                        c -> c.getBean(DeviceWipeDataFetcher.class).wipeWindowsDevice(wipeInput, PRINCIPAL)),
                Named.of("mutation wipeMacDevice",
                        c -> c.getBean(MacWipeDataFetcher.class).wipeMacDevice(macWipeInput, PRINCIPAL)),
                Named.of("mutation revealMacEnrollmentLink",
                        c -> c.getBean(MacEnrollmentDataFetcher.class).revealMacEnrollmentLink(PRINCIPAL)),
                Named.of("mutation setOrganizationLockScreenMessage",
                        c -> c.getBean(LockScreenMessageDataFetcher.class)
                                .setOrganizationLockScreenMessage("org-1", "Call IT", PRINCIPAL)));
    }

    private static Named<Consumer<ApplicationContext>> apiKeys(String name, Consumer<ApiKeyController> call) {
        return Named.of(name, c -> call.accept(c.getBean(ApiKeyController.class)));
    }

    private static Named<Consumer<ApplicationContext>> sso(String name, Consumer<SSOConfigController> call) {
        return Named.of(name, c -> call.accept(c.getBean(SSOConfigController.class)));
    }

    @SpringBootConfiguration
    @EnableMethodSecurity
    @Import({ApiKeyController.class, SSOConfigController.class, DeviceWipeDataFetcher.class, MacWipeDataFetcher.class,
            MacEnrollmentDataFetcher.class,
            ApiKeyAccess.class, AccessSecurityConfiguration.class, GrantRules.class,
            LockScreenMessageDataFetcher.class, ApiServiceAudit.class})
    static class AdminEndpointsApp {
    }
}