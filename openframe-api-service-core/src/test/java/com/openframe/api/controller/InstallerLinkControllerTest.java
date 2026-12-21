package com.openframe.api.controller;

import com.openframe.api.exception.InstallerFileUnavailableException;
import com.openframe.api.exception.InstallerLinkNotFoundException;
import com.openframe.api.exception.InstallerLinkRateLimitedException;
import com.openframe.api.service.installer.InstallerDownload;
import com.openframe.api.service.installer.InstallerLinkFileService;
import com.openframe.api.service.installer.InstallerLinkRateLimiter;
import com.openframe.core.exception.BaseGlobalExceptionHandler;
import com.openframe.data.document.installer.InstallerPlatform;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class InstallerLinkControllerTest {

    private static final String TOKEN = "Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aEu";
    private static final String FILE_PATH = "/installer/file/" + TOKEN;
    private static final String INFO_PATH = FILE_PATH + "/info";
    private static final String CLIENT_IP_HEADER = "X-Client-Ip";
    private static final String CLIENT_IP = "203.0.113.9";
    private static final String SOCKET_ADDRESS = "127.0.0.1";
    private static final String MSP_NAME = "Acme IT";
    private static final String FILE_NAME = "OpenFrame-Setup_acme_TQcXKEOn9y30W22Ukai9IBfAOwXVU4oD.exe";
    private static final byte[] FILE = {77, 90, 1, 2, 3};

    @Mock
    private InstallerLinkFileService installerLinkFileService;
    @Mock
    private InstallerLinkRateLimiter installerLinkRateLimiter;

    @InjectMocks
    private InstallerLinkController controller;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new BaseGlobalExceptionHandler())
                .build();
    }

    @Test
    void info_liveLink_returnsTheMspName() throws Exception {
        // setup
        when(installerLinkFileService.mspNameOf(TOKEN)).thenReturn(MSP_NAME);

        // execution
        // verifications
        mockMvc.perform(get(INFO_PATH).header(CLIENT_IP_HEADER, CLIENT_IP))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mspName").value(MSP_NAME));
    }

    @Test
    void info_edgeAddressPresent_limitCountedOnTheEdgeAddress() throws Exception {
        // setup
        when(installerLinkFileService.mspNameOf(TOKEN)).thenReturn(MSP_NAME);

        // execution
        mockMvc.perform(get(INFO_PATH).header(CLIENT_IP_HEADER, CLIENT_IP));

        // verifications
        verify(installerLinkRateLimiter).checkIp(CLIENT_IP);
    }

    @Test
    void info_noEdgeAddress_limitCountedOnTheSocketAddress() throws Exception {
        // setup
        when(installerLinkFileService.mspNameOf(TOKEN)).thenReturn(MSP_NAME);

        // execution
        mockMvc.perform(get(INFO_PATH));

        // verifications
        verify(installerLinkRateLimiter).checkIp(SOCKET_ADDRESS);
    }

    @Test
    void info_linkNoLongerValid_returns404WithItsErrorCode() throws Exception {
        // setup
        when(installerLinkFileService.mspNameOf(TOKEN)).thenThrow(new InstallerLinkNotFoundException());

        // execution
        // verifications
        mockMvc.perform(get(INFO_PATH).header(CLIENT_IP_HEADER, CLIENT_IP))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("INSTALLER_LINK_NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("This installer link is no longer valid."));
    }

    @Test
    void info_tooManyRequests_returns429AndLooksNothingUp() throws Exception {
        // setup
        doThrow(new InstallerLinkRateLimitedException()).when(installerLinkRateLimiter).checkIp(CLIENT_IP);

        // execution
        // verifications
        mockMvc.perform(get(INFO_PATH).header(CLIENT_IP_HEADER, CLIENT_IP))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("INSTALLER_RATE_LIMITED"));
        verifyNoInteractions(installerLinkFileService);
    }

    @Test
    void file_windows_returnsTheFileAsAnAttachmentThatIsNotCached() throws Exception {
        // setup
        when(installerLinkFileService.file(TOKEN, InstallerPlatform.WINDOWS)).thenReturn(new InstallerDownload(null, FILE_NAME, FILE));

        // execution
        // verifications
        mockMvc.perform(get(FILE_PATH).param("platform", "windows").header(CLIENT_IP_HEADER, CLIENT_IP))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + FILE_NAME + "\""))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/octet-stream"))
                .andExpect(content().bytes(FILE));
    }

    @Test
    void file_macos_passesTheMacosPlatform() throws Exception {
        // setup
        when(installerLinkFileService.file(TOKEN, InstallerPlatform.MACOS))
                .thenReturn(new InstallerDownload(null, "OpenFrame-Setup_acme_TQcXKEOn9y30W22Ukai9IBfAOwXVU4oD.pkg", FILE));

        // execution
        // verifications
        mockMvc.perform(get(FILE_PATH).param("platform", "macos").header(CLIENT_IP_HEADER, CLIENT_IP))
                .andExpect(status().isOk())
                .andExpect(content().bytes(FILE));
    }

    @Test
    void file_request_limitCountedOnTheEdgeAddress() throws Exception {
        // setup
        when(installerLinkFileService.file(TOKEN, InstallerPlatform.WINDOWS)).thenReturn(new InstallerDownload(null, FILE_NAME, FILE));

        // execution
        mockMvc.perform(get(FILE_PATH).param("platform", "windows").header(CLIENT_IP_HEADER, CLIENT_IP));

        // verifications
        verify(installerLinkRateLimiter).checkIp(CLIENT_IP);
    }

    @ParameterizedTest
    @ValueSource(strings = {"linux", "", " ", "Windows", "windows,macos"})
    void file_platformOtherThanWindowsOrMacos_returns400AndLooksNothingUp(String platform) throws Exception {
        // setup

        // execution
        // verifications
        mockMvc.perform(get(FILE_PATH).param("platform", platform).header(CLIENT_IP_HEADER, CLIENT_IP))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(installerLinkFileService);
    }

    @Test
    void file_noPlatform_returns400AndLooksNothingUp() throws Exception {
        // setup

        // execution
        // verifications
        mockMvc.perform(get(FILE_PATH).header(CLIENT_IP_HEADER, CLIENT_IP))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(installerLinkFileService);
    }

    @Test
    void file_linkNoLongerValid_returns404WithItsErrorCode() throws Exception {
        // setup
        when(installerLinkFileService.file(TOKEN, InstallerPlatform.WINDOWS)).thenThrow(new InstallerLinkNotFoundException());

        // execution
        // verifications
        mockMvc.perform(get(FILE_PATH).param("platform", "windows").header(CLIENT_IP_HEADER, CLIENT_IP))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("INSTALLER_LINK_NOT_FOUND"));
    }

    @Test
    void file_tooManyRequests_returns429AndFetchesNothing() throws Exception {
        // setup
        doThrow(new InstallerLinkRateLimitedException()).when(installerLinkRateLimiter).checkIp(CLIENT_IP);

        // execution
        // verifications
        mockMvc.perform(get(FILE_PATH).param("platform", "windows").header(CLIENT_IP_HEADER, CLIENT_IP))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("INSTALLER_RATE_LIMITED"));
        verifyNoInteractions(installerLinkFileService);
    }

    @Test
    void file_fileUnavailable_returns502WithItsErrorCode() throws Exception {
        // setup
        when(installerLinkFileService.file(TOKEN, InstallerPlatform.WINDOWS)).thenThrow(new InstallerFileUnavailableException());

        // execution
        // verifications
        mockMvc.perform(get(FILE_PATH).param("platform", "windows").header(CLIENT_IP_HEADER, CLIENT_IP))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("INSTALLER_FILE_UNAVAILABLE"));
    }

    @Test
    void controller_callerRule_openToAnonymousCallers() {
        // setup

        // execution
        PreAuthorize rule = InstallerLinkController.class.getAnnotation(PreAuthorize.class);

        // verifications
        assertThat(rule).isNull();
    }
}
