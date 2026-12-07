package com.openframe.api.datafetcher.rmm;

import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallPreviewUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallRequestResponse;
import com.openframe.api.service.rmm.osupdate.OsUpdateInstallService;
import com.openframe.data.document.rmm.script.ExecutionSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateInstallDataFetcherTest {

    private static final String ACTING_USER_ID = "user-1";
    private static final String MACHINE_ID = "machine-1";
    private static final String OS_UPDATE_ID = "6aff19c07ce86a3f0386ff82";
    private static final String INSTALL_REQUEST_ID = "request-1";
    private static final String IDENTIFIER = "a1b2c3d4-0000-4444-8888-99aabbccddee:201";

    @Mock private OsUpdateInstallService osUpdateInstallService;

    @InjectMocks private OsUpdateInstallDataFetcher dataFetcher;

    private OsUpdateInstallInput input;
    private OsUpdateInstallRequestResponse installRequest;
    private OsUpdateInstallPreviewResponse preview;

    @BeforeEach
    void setUp() {
        input = OsUpdateInstallInput.builder().machineId(MACHINE_ID).osUpdateId(OS_UPDATE_ID).build();
        installRequest = OsUpdateInstallRequestResponse.builder().id(INSTALL_REQUEST_ID).deviceCount(1).build();
        OsUpdateInstallPreviewUpdateResponse previewOfTheUpdate =
                OsUpdateInstallPreviewUpdateResponse.builder().identifier(IDENTIFIER).deviceCount(1).build();
        List<OsUpdateInstallPreviewUpdateResponse> updates = List.of(previewOfTheUpdate);
        preview = OsUpdateInstallPreviewResponse.builder()
                .updates(updates)
                .deviceCount(1)
                .onlineDeviceCount(1)
                .offlineDeviceCount(0)
                .build();
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .claim("sub", ACTING_USER_ID)
                .build();
        JwtAuthenticationToken authentication = new JwtAuthenticationToken(jwt, AuthorityUtils.NO_AUTHORITIES);
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void installOsUpdates_signedInUser_requestTheServiceSendsForThatUserAsAManualOne() {
        // setup
        when(osUpdateInstallService.installOsUpdates(input, ACTING_USER_ID, ExecutionSource.MANUAL))
                .thenReturn(installRequest);

        // execution
        OsUpdateInstallRequestResponse sent = dataFetcher.installOsUpdates(input);

        // verifications
        assertThat(sent).isSameAs(installRequest);
    }

    @Test
    void retryFailedOsUpdates_signedInUser_retryTheServiceSendsForThatUserAsAManualOne() {
        // setup
        when(osUpdateInstallService.retryFailedOsUpdates(input, ACTING_USER_ID, ExecutionSource.MANUAL))
                .thenReturn(installRequest);

        // execution
        OsUpdateInstallRequestResponse sent = dataFetcher.retryFailedOsUpdates(input);

        // verifications
        assertThat(sent).isSameAs(installRequest);
    }

    @Test
    void osUpdateInstallPreview_failedOnly_previewOfTheRetry() {
        // setup
        when(osUpdateInstallService.previewInstall(input, true)).thenReturn(preview);

        // execution
        OsUpdateInstallPreviewResponse found = dataFetcher.osUpdateInstallPreview(input, true);

        // verifications
        assertThat(found).isSameAs(preview);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(booleans = false)
    void osUpdateInstallPreview_failedOnlyNotAsked_previewOfTheInstall(Boolean failedOnly) {
        // setup
        when(osUpdateInstallService.previewInstall(input, false)).thenReturn(preview);

        // execution
        OsUpdateInstallPreviewResponse found = dataFetcher.osUpdateInstallPreview(input, failedOnly);

        // verifications
        assertThat(found).isSameAs(preview);
    }
}
