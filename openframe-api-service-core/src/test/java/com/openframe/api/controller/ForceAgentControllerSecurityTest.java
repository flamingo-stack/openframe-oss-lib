package com.openframe.api.controller;

import com.openframe.security.access.AccessSecurityConfiguration;
import com.openframe.api.dto.force.request.ForceClientFeatureFlagsRequest;
import com.openframe.api.dto.force.request.ForceClientUninstallRequest;
import com.openframe.api.dto.force.request.ForceToolInstallationAllRequest;
import com.openframe.api.dto.force.request.ForceToolInstallationRequest;
import com.openframe.api.dto.force.request.ForceToolReinstallationRequest;
import com.openframe.api.dto.update.ForceClientUpdateRequest;
import com.openframe.api.dto.update.ForceToolAgentUpdateAllRequest;
import com.openframe.api.dto.update.ForceToolAgentUpdateRequest;
import com.openframe.api.service.ForceClientFeatureFlagsService;
import com.openframe.api.service.ForceClientUninstallService;
import com.openframe.api.service.ForceClientUpdateService;
import com.openframe.api.service.ForceToolAgentUpdateService;
import com.openframe.api.service.ForceToolInstallationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.verifyNoInteractions;

@SpringBootTest(
        classes = ForceAgentControllerSecurityTest.ForceAgentApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class ForceAgentControllerSecurityTest {

    @MockitoBean private ForceToolInstallationService toolInstallationService;
    @MockitoBean private ForceClientUpdateService clientUpdateService;
    @MockitoBean private ForceToolAgentUpdateService toolAgentUpdateService;
    @MockitoBean private ForceClientUninstallService clientUninstallService;
    @MockitoBean private ForceClientFeatureFlagsService clientFeatureFlagsService;

    @Autowired private ForceAgentController controller;

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @MethodSource("endpoints")
    void forceEndpoint_adminCaller_isAllowed(Consumer<ForceAgentController> endpoint) {
        // setup
        signIn(List.of("ADMIN"));

        // execution
        Throwable thrown = catchThrowable(() -> endpoint.accept(controller));

        // verifications
        assertThat(thrown).isNull();
    }

    @ParameterizedTest
    @MethodSource("endpoints")
    void forceEndpoint_ownerCaller_isAllowed(Consumer<ForceAgentController> endpoint) {
        // setup
        signIn(List.of("OWNER"));

        // execution
        Throwable thrown = catchThrowable(() -> endpoint.accept(controller));

        // verifications
        assertThat(thrown).isNull();
    }

    @ParameterizedTest
    @MethodSource("endpoints")
    void forceEndpoint_callerWithoutRole_accessDeniedAndNothingSent(Consumer<ForceAgentController> endpoint) {
        // setup
        signIn(List.of());

        // execution
        Throwable thrown = catchThrowable(() -> endpoint.accept(controller));

        // verifications
        assertThat(thrown)
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Access Denied");
        verifyNoInteractions(toolInstallationService, clientUpdateService, toolAgentUpdateService,
                clientUninstallService, clientFeatureFlagsService);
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

    private static Stream<Named<Consumer<ForceAgentController>>> endpoints() {
        return Stream.of(
                endpoint("tool-agent/install", c -> c.forceToolInstallation(new ForceToolInstallationRequest())),
                endpoint("client/update", c -> c.forceClientUpdate(new ForceClientUpdateRequest())),
                endpoint("tool-agent/update", c -> c.forceToolAgentUpdate(new ForceToolAgentUpdateRequest())),
                endpoint("client/uninstall", c -> c.forceClientUninstall(new ForceClientUninstallRequest())),
                endpoint("client/feature-flags", c -> c.forceClientFeatureFlags(new ForceClientFeatureFlagsRequest())),
                endpoint("client/update/all", ForceAgentController::forceClientUpdateAll),
                endpoint("tool-agent/install/all",
                        c -> c.forceToolInstallationAll(new ForceToolInstallationAllRequest())),
                endpoint("tool-agent/update/all", c -> c.forceToolAgentUpdateAll(new ForceToolAgentUpdateAllRequest())),
                endpoint("tool-agent/reinstall", c -> c.forceToolReinstallation(new ForceToolReinstallationRequest())),
                endpoint("tool-agent/reinstall/all",
                        c -> c.forceToolReinstallationAll(new ForceToolInstallationAllRequest())));
    }

    private static Named<Consumer<ForceAgentController>> endpoint(String path, Consumer<ForceAgentController> call) {
        return Named.of(path, call);
    }

    @SpringBootConfiguration
    @EnableMethodSecurity
    @Import({ForceAgentController.class, AccessSecurityConfiguration.class})
    static class ForceAgentApp {
    }
}