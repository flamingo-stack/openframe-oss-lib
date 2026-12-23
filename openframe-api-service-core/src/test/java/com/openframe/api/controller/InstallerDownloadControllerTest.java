package com.openframe.api.controller;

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
import com.openframe.data.service.OrganizationService;
import com.openframe.api.service.CustomerScopeGuard;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.RequiresPermission;
import com.openframe.api.exception.InstallerFileUnavailableException;
import com.openframe.api.exception.InstallerNotAvailableException;
import com.openframe.api.service.installer.InstallerDownload;
import com.openframe.api.service.installer.InstallerDownloadService;
import com.openframe.core.exception.BaseGlobalExceptionHandler;
import com.openframe.core.exception.ErrorCode;
import com.openframe.core.exception.NotFoundException;
import com.openframe.data.document.installer.InstallerPlatform;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class InstallerDownloadControllerTest {

    private static final String PATH = "/installer/download";
    private static final String ORGANIZATION_ID = "org-1";
    private static final String USER_ID = "admin-1";
    private static final String CODE_ID = "code-1";
    private static final String FILE_NAME = "OpenFrame-Setup_acme_Zyxwvutsrqponmlkjihgfedcba987654.exe";
    private static final byte[] FILE = {77, 90, 1, 2, 3};

    @Mock
    private InstallerDownloadService installerDownloadService;
    @Mock
    private OrganizationService organizationService;

    private InstallerDownloadController controller;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        controller = new InstallerDownloadController(installerDownloadService,
                new CustomerScopeGuard(organizationService));
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AdminPrincipalResolver())
                .setControllerAdvice(new BaseGlobalExceptionHandler())
                .build();
    }

    @Test
    void download_windows_returnsTheFileAsAnAttachmentThatIsNotCached() throws Exception {
        // setup
        when(installerDownloadService.download(ORGANIZATION_ID, InstallerPlatform.WINDOWS, USER_ID))
                .thenReturn(new InstallerDownload(CODE_ID, FILE_NAME, FILE));

        // execution
        // verifications
        mockMvc.perform(get(PATH).param("organizationId", ORGANIZATION_ID).param("platform", "windows"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + FILE_NAME + "\""))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/octet-stream"))
                .andExpect(header().longValue(HttpHeaders.CONTENT_LENGTH, 5))
                .andExpect(content().bytes(FILE));
    }

    @Test
    void download_macos_passesTheMacosPlatform() throws Exception {
        // setup
        when(installerDownloadService.download(ORGANIZATION_ID, InstallerPlatform.MACOS, USER_ID))
                .thenReturn(new InstallerDownload(CODE_ID, "OpenFrame-Setup_acme_Zyxwvutsrqponmlkjihgfedcba987654.pkg", FILE));

        // execution
        // verifications
        mockMvc.perform(get(PATH).param("organizationId", ORGANIZATION_ID).param("platform", "macos"))
                .andExpect(status().isOk())
                .andExpect(content().bytes(FILE));
    }

    @ParameterizedTest
    @ValueSource(strings = {"linux", "", " ", "Windows", "WINDOWS", "windows,macos"})
    void download_platformOtherThanWindowsOrMacos_returns400AndCreatesNothing(String platform) throws Exception {
        // setup

        // execution
        // verifications
        mockMvc.perform(get(PATH).param("organizationId", ORGANIZATION_ID).param("platform", platform))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(installerDownloadService);
    }

    @Test
    void download_noPlatform_returns400AndCreatesNothing() throws Exception {
        // setup

        // execution
        // verifications
        mockMvc.perform(get(PATH).param("organizationId", ORGANIZATION_ID))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(installerDownloadService);
    }

    @Test
    void download_noOrganization_returns400AndCreatesNothing() throws Exception {
        // setup

        // execution
        // verifications
        mockMvc.perform(get(PATH).param("platform", "windows"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(installerDownloadService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void download_blankOrganization_returns400AndCreatesNothing(String organizationId) throws Exception {
        // setup

        // execution
        // verifications
        mockMvc.perform(get(PATH).param("organizationId", organizationId).param("platform", "windows"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(installerDownloadService);
    }

    @Test
    void download_organizationUnknown_returns404() throws Exception {
        // setup
        when(installerDownloadService.download(ORGANIZATION_ID, InstallerPlatform.WINDOWS, USER_ID))
                .thenThrow(new NotFoundException(ErrorCode.ORGANIZATION_NOT_FOUND, "Organization not found"));

        // execution
        // verifications
        mockMvc.perform(get(PATH).param("organizationId", ORGANIZATION_ID).param("platform", "windows"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORGANIZATION_NOT_FOUND"));
    }

    @Test
    void download_companyNameNotAllowed_returns409WithItsErrorCode() throws Exception {
        // setup
        when(installerDownloadService.download(ORGANIZATION_ID, InstallerPlatform.WINDOWS, USER_ID))
                .thenThrow(new InstallerNotAvailableException());

        // execution
        // verifications
        mockMvc.perform(get(PATH).param("organizationId", ORGANIZATION_ID).param("platform", "windows"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSTALLER_NOT_AVAILABLE"))
                .andExpect(jsonPath("$.message").value("Installer files are not available for this account. Contact support."));
    }

    @Test
    void download_fileUnavailable_returns502WithItsErrorCode() throws Exception {
        // setup
        when(installerDownloadService.download(ORGANIZATION_ID, InstallerPlatform.WINDOWS, USER_ID))
                .thenThrow(new InstallerFileUnavailableException());

        // execution
        // verifications
        mockMvc.perform(get(PATH).param("organizationId", ORGANIZATION_ID).param("platform", "windows"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("INSTALLER_FILE_UNAVAILABLE"));
    }

    @Test
    void download_callerRule_devicesManage() {
        // setup

        // execution
        RequiresPermission rule = InstallerDownloadController.class.getAnnotation(RequiresPermission.class);

        // verifications
        assertThat(rule).isNotNull();
        assertThat(rule.value()).isEqualTo(Permissions.DEVICES_MANAGE);
    }

    @Test
    void download_personLimitedToA_installerOfCustomerB_notFoundAndNothingCreated() throws Exception {
        // setup
        signInScopedTo("org-a");
        when(organizationService.getOrganizationByOrganizationId("org-b")).thenReturn(Optional.empty());

        // execution
        // verifications
        mockMvc.perform(get(PATH).param("organizationId", "org-b").param("platform", "windows"))
                .andExpect(status().isNotFound());
        verifyNoInteractions(installerDownloadService);
    }

    @Test
    void download_callerNotLimited_customerNotLookedUp() throws Exception {
        // setup
        when(installerDownloadService.download(ORGANIZATION_ID, InstallerPlatform.WINDOWS, USER_ID))
                .thenReturn(new InstallerDownload(CODE_ID, FILE_NAME, FILE));

        // execution
        // verifications
        mockMvc.perform(get(PATH).param("organizationId", ORGANIZATION_ID).param("platform", "windows"))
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
}
