package com.openframe.api.service.installer;

import com.openframe.audit.AuditExpressions;
import com.openframe.audit.Audited;
import com.openframe.data.document.installer.InstallerPlatform;
import com.openframe.graphql.relay.RelayIdCodec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(MockitoExtension.class)
class InstallerDownloadServiceAuditTargetTest {

    private static final String CODE_ID = "code-1";
    private static final Object[] ARGUMENTS = {"org-1", InstallerPlatform.WINDOWS, "admin-1"};

    @Mock
    private RelayIdCodec relayIdCodec;

    private AuditExpressions auditExpressions;
    private InstallerDownload download;

    @BeforeEach
    void setUp() {
        auditExpressions = new AuditExpressions(relayIdCodec);
        download = InstallerDownload.builder().installCodeId(CODE_ID).build();
    }

    @Test
    void download_auditTarget_isTheStoredInstallCodeId() throws NoSuchMethodException {
        // setup
        Method downloadMethod = InstallerDownloadService.class.getMethod("download", String.class,
                InstallerPlatform.class, String.class);
        String targetId = downloadMethod.getAnnotation(Audited.class).targetId();

        // execution
        String evaluated = auditExpressions.evaluate(targetId, downloadMethod, ARGUMENTS, download);

        // verifications
        assertThat(evaluated).isEqualTo(CODE_ID);
    }
}
