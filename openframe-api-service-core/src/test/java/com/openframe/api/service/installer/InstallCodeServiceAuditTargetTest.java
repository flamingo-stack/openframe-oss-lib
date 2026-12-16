package com.openframe.api.service.installer;

import com.openframe.audit.AuditExpressions;
import com.openframe.audit.Audited;
import com.openframe.data.document.installer.InstallCode;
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
class InstallCodeServiceAuditTargetTest {

    private static final String CODE = "Abcdefghijklmnopqrstuvwxyz012345";
    private static final String CODE_ID = "code-1";
    private static final Object[] ARGUMENTS = {"org-1", InstallerPlatform.WINDOWS, "admin-1", "Acme IT"};

    @Mock
    private RelayIdCodec relayIdCodec;

    private AuditExpressions auditExpressions;
    private IssuedInstallCode issued;

    @BeforeEach
    void setUp() {
        auditExpressions = new AuditExpressions(relayIdCodec);
        InstallCode installCode = InstallCode.builder().id(CODE_ID).build();
        issued = IssuedInstallCode.builder().code(CODE).installCode(installCode).build();
    }

    @Test
    void issue_auditTarget_isTheStoredInstallCodeId() throws NoSuchMethodException {
        // setup
        Method issue = InstallCodeService.class.getMethod("issue", String.class, InstallerPlatform.class,
                String.class, String.class);
        String targetId = issue.getAnnotation(Audited.class).targetId();

        // execution
        String evaluated = auditExpressions.evaluate(targetId, issue, ARGUMENTS, issued);

        // verifications
        assertThat(evaluated).isEqualTo(CODE_ID);
    }
}
