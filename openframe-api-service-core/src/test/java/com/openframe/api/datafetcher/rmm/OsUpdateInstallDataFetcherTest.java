package com.openframe.api.datafetcher.rmm;

import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallInput;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallPreviewResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallPreviewUpdateResponse;
import com.openframe.api.dto.rmm.osupdate.OsUpdateInstallRequestResponse;
import com.openframe.api.service.rmm.osupdate.OsUpdateInstallService;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OsUpdateInstallDataFetcherTest {

    private static final String MACHINE_ID = "machine-1";
    private static final String OS_UPDATE_ID = "6aff19c07ce86a3f0386ff82";
    private static final String INSTALL_REQUEST_ID = "request-1";
    private static final String IDENTIFIER = "a1b2c3d4-0000-4444-8888-99aabbccddee:201";
    private static final String TECHNICIAN_ID = "user-1";

    @Mock private OsUpdateInstallService osUpdateInstallService;

    @InjectMocks private OsUpdateInstallDataFetcher dataFetcher;

    private OsUpdateInstallInput input;
    private OsUpdateInstallRequestResponse installRequest;
    private OsUpdateInstallPreviewResponse preview;
    private AuthPrincipal technician;

    @BeforeEach
    void setUp() {
        technician = AuthPrincipal.builder().id(TECHNICIAN_ID).build();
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
    }

    @Test
    void installOsUpdates_input_requestTheServiceSendsForTheTechnician() {
        // setup
        when(osUpdateInstallService.installOsUpdates(input, TECHNICIAN_ID)).thenReturn(installRequest);

        // execution
        OsUpdateInstallRequestResponse sent = dataFetcher.installOsUpdates(input, technician);

        // verifications
        assertThat(sent).isSameAs(installRequest);
    }

    @Test
    void retryFailedOsUpdates_input_retryTheServiceSendsForTheTechnician() {
        // setup
        when(osUpdateInstallService.retryFailedOsUpdates(input, TECHNICIAN_ID)).thenReturn(installRequest);

        // execution
        OsUpdateInstallRequestResponse sent = dataFetcher.retryFailedOsUpdates(input, technician);

        // verifications
        assertThat(sent).isSameAs(installRequest);
    }

    @Test
    void osUpdateInstallPreview_input_previewOfTheInstall() {
        // setup
        when(osUpdateInstallService.previewInstall(input)).thenReturn(preview);

        // execution
        OsUpdateInstallPreviewResponse found = dataFetcher.osUpdateInstallPreview(input);

        // verifications
        assertThat(found).isSameAs(preview);
    }

    @Test
    void osUpdateRetryFailedPreview_input_previewOfTheRetry() {
        // setup
        when(osUpdateInstallService.previewRetryFailed(input)).thenReturn(preview);

        // execution
        OsUpdateInstallPreviewResponse found = dataFetcher.osUpdateRetryFailedPreview(input);

        // verifications
        assertThat(found).isSameAs(preview);
    }
}
