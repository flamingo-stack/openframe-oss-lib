package com.openframe.api.controller;

import com.openframe.api.service.CustomerScopeGuard;
import java.util.Set;
import java.util.Optional;
import java.util.List;
import org.springframework.security.core.context.SecurityContextHolder;
import org.junit.jupiter.api.AfterEach;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.Access;
import com.openframe.data.document.organization.Organization;
import com.openframe.data.service.OrganizationService;
import com.openframe.api.exception.InstallerLinkEmailLimitedException;
import com.openframe.api.exception.InstallerLinkEmailUnavailableException;
import com.openframe.api.service.installer.InstallerFilesService;
import com.openframe.api.service.installer.InstallerLink;
import com.openframe.api.service.installer.InstallerLinkService;
import com.openframe.core.exception.BaseGlobalExceptionHandler;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class InstallCodeControllerTest {

    private static final String LINKS_PATH = "/installer/links";
    private static final String REVOKE_ALL_PATH = "/installer/revoke-all";
    private static final String ACTIVE_FILES_PATH = "/installer/active-files";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String USER_ID = "admin-1";
    private static final String EMAIL = "client@example.com";
    private static final String LINK = "https://acme.openframe.ai/install/?token=Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aEu";
    private static final String LONGEST_EMAIL = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "."
            + "d".repeat(61);
    private static final String TOO_LONG_EMAIL = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "."
            + "d".repeat(62);

    @Mock
    private InstallerLinkService installerLinkService;
    @Mock
    private InstallerFilesService installerFilesService;
    @Mock
    private OrganizationService organizationService;

    private InstallCodeController controller;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        controller = new InstallCodeController(installerLinkService, installerFilesService,
                new CustomerScopeGuard(organizationService));
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AdminPrincipalResolver())
                .setControllerAdvice(new BaseGlobalExceptionHandler())
                .build();
    }

    @Test
    void createLink_withEmail_returns201WithTheLinkEmailed() throws Exception {
        // setup
        when(installerLinkService.create(ORGANIZATION_ID, EMAIL, USER_ID))
                .thenReturn(new InstallerLink(LINK, true));

        // execution
        // verifications
        mockMvc.perform(post(LINKS_PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"organizationId\":\"org-1\",\"email\":\"client@example.com\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.link").value(LINK))
                .andExpect(jsonPath("$.emailed").value(true));
    }

    @Test
    void createLink_withoutEmail_createsTheLinkWithNoRecipient() throws Exception {
        // setup
        when(installerLinkService.create(ORGANIZATION_ID, null, USER_ID))
                .thenReturn(new InstallerLink(LINK, false));

        // execution
        // verifications
        mockMvc.perform(post(LINKS_PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"organizationId\":\"org-1\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.emailed").value(false));
        verify(installerLinkService).create(ORGANIZATION_ID, null, USER_ID);
    }

    @Test
    void createLink_longestValidEmail_accepted() throws Exception {
        // setup
        when(installerLinkService.create(ORGANIZATION_ID, LONGEST_EMAIL, USER_ID))
                .thenReturn(new InstallerLink(LINK, true));

        // execution
        // verifications
        mockMvc.perform(post(LINKS_PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"organizationId\":\"org-1\",\"email\":\"" + LONGEST_EMAIL + "\"}"))
                .andExpect(status().isCreated());
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-an-email", "client@", "@example.com", "client@example.com, other@example.com",
            " client@example.com", "client@example.com "})
    void createLink_malformedEmail_returns400AndCreatesNothing(String email) throws Exception {
        // setup

        // execution
        // verifications
        mockMvc.perform(post(LINKS_PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"organizationId\":\"org-1\",\"email\":\"" + email + "\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(installerLinkService);
    }

    @Test
    void createLink_emailLongerThan254_returns400AndCreatesNothing() throws Exception {
        // setup

        // execution
        // verifications
        mockMvc.perform(post(LINKS_PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"organizationId\":\"org-1\",\"email\":\"" + TOO_LONG_EMAIL + "\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(installerLinkService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"organizationId\":\"\"}", "{\"organizationId\":\" \"}"})
    void createLink_noOrganization_returns400AndCreatesNothing(String body) throws Exception {
        // setup

        // execution
        // verifications
        mockMvc.perform(post(LINKS_PATH).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(installerLinkService);
    }

    @Test
    void createLink_organizationUnknown_returns404() throws Exception {
        // setup
        when(installerLinkService.create(ORGANIZATION_ID, null, USER_ID))
                .thenThrow(new NotFoundException(ErrorCode.ORGANIZATION_NOT_FOUND, "Organization not found"));

        // execution
        // verifications
        mockMvc.perform(post(LINKS_PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"organizationId\":\"org-1\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORGANIZATION_NOT_FOUND"));
    }

    @Test
    void createLink_dailyEmailLimitReached_returns429WithItsErrorCode() throws Exception {
        // setup
        when(installerLinkService.create(ORGANIZATION_ID, EMAIL, USER_ID))
                .thenThrow(new InstallerLinkEmailLimitedException());

        // execution
        // verifications
        mockMvc.perform(post(LINKS_PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"organizationId\":\"org-1\",\"email\":\"client@example.com\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("INSTALLER_LINK_EMAIL_LIMITED"));
    }

    @Test
    void createLink_emailNotSent_returns503WithItsErrorCode() throws Exception {
        // setup
        when(installerLinkService.create(ORGANIZATION_ID, EMAIL, USER_ID))
                .thenThrow(new InstallerLinkEmailUnavailableException());

        // execution
        // verifications
        mockMvc.perform(post(LINKS_PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"organizationId\":\"org-1\",\"email\":\"client@example.com\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("INSTALLER_LINK_EMAIL_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("The email could not be sent. Copy the link instead."));
    }

    @Test
    void revokeAll_knownOrganization_returnsHowManyWereRevoked() throws Exception {
        // setup
        when(installerFilesService.revokeAll(ORGANIZATION_ID)).thenReturn(3L);

        // execution
        // verifications
        mockMvc.perform(post(REVOKE_ALL_PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"organizationId\":\"org-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revoked").value(3));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"organizationId\":\"\"}", "{\"organizationId\":\" \"}"})
    void revokeAll_noOrganization_returns400AndRevokesNothing(String body) throws Exception {
        // setup

        // execution
        // verifications
        mockMvc.perform(post(REVOKE_ALL_PATH).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(installerFilesService);
    }

    @Test
    void revokeAll_organizationUnknown_returns404() throws Exception {
        // setup
        when(installerFilesService.revokeAll(ORGANIZATION_ID))
                .thenThrow(new NotFoundException(ErrorCode.ORGANIZATION_NOT_FOUND, "Organization not found"));

        // execution
        // verifications
        mockMvc.perform(post(REVOKE_ALL_PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"organizationId\":\"org-1\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORGANIZATION_NOT_FOUND"));
    }

    @Test
    void activeFiles_knownOrganization_returnsTheCount() throws Exception {
        // setup
        when(installerFilesService.countActive(ORGANIZATION_ID)).thenReturn(4L);

        // execution
        // verifications
        mockMvc.perform(get(ACTIVE_FILES_PATH).param("organizationId", ORGANIZATION_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(4));
    }

    @Test
    void activeFiles_noOrganization_returns400() throws Exception {
        // setup

        // execution
        // verifications
        mockMvc.perform(get(ACTIVE_FILES_PATH))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(installerFilesService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void activeFiles_blankOrganization_returns400(String organizationId) throws Exception {
        // setup

        // execution
        // verifications
        mockMvc.perform(get(ACTIVE_FILES_PATH).param("organizationId", organizationId))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(installerFilesService);
    }

    @Test
    void controller_callerRule_devicesManage() {
        // setup

        // execution
        RequiresPermission rule = InstallCodeController.class.getAnnotation(RequiresPermission.class);

        // verifications
        assertThat(rule).isNotNull();
        assertThat(rule.value()).isEqualTo(Permissions.DEVICES_MANAGE);
    }

    private static class AdminPrincipalResolver implements HandlerMethodArgumentResolver {

        @Override
        public boolean supportsParameter(MethodParameter parameter) {
            return AuthPrincipal.class.isAssignableFrom(parameter.getParameterType());
        }

        @Override
        public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                      NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
            return AuthPrincipal.builder().id(USER_ID).build();
        }
    }

    @Test
    void personLimitedToA_customerB_notFoundAndNothingRuns() throws Exception {
        // setup
        signInScopedTo("org-a");
        when(organizationService.getOrganizationByOrganizationId("org-b")).thenReturn(Optional.empty());

        // execution
        // verifications
        mockMvc.perform(post(LINKS_PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"organizationId\":\"org-b\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post(REVOKE_ALL_PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"organizationId\":\"org-b\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(ACTIVE_FILES_PATH).param("organizationId", "org-b"))
                .andExpect(status().isNotFound());
        verifyNoInteractions(installerLinkService, installerFilesService);
    }

    @Test
    void personLimitedToA_customerA_linkCreated() throws Exception {
        // setup
        signInScopedTo("org-a");
        when(organizationService.getOrganizationByOrganizationId("org-a")).thenReturn(Optional.of(new Organization()));
        when(installerLinkService.create("org-a", null, USER_ID)).thenReturn(new InstallerLink(LINK, false));

        // execution
        // verifications
        mockMvc.perform(post(LINKS_PATH).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"organizationId\":\"org-a\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void callerNotLimited_customerNotLookedUp() throws Exception {
        // setup
        when(installerFilesService.countActive(ORGANIZATION_ID)).thenReturn(2L);

        // execution
        // verifications
        mockMvc.perform(get(ACTIVE_FILES_PATH).param("organizationId", ORGANIZATION_ID))
                .andExpect(status().isOk());
        verifyNoInteractions(organizationService);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static void signInScopedTo(String... organizationIds) {
        AuthPrincipal principal = AuthPrincipal.builder().id(USER_ID).roles(List.of()).build();
        Access access = new Access.WithRole(PrincipalType.STAFF, BuiltInRole.TECHNICIAN.getId(),
                BuiltInRole.TECHNICIAN.getTemplateLevels(), CustomerScope.of(Set.of(organizationIds)));
        SecurityContextHolder.getContext().setAuthentication(new AccessAuthentication(principal, null, access));
    }
}
