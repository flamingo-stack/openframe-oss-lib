package com.openframe.api.service.installer;

import com.openframe.audit.AuditExpressions;
import com.openframe.audit.Audited;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.installer.InstallCode;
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

    private static final String CODE_ID = "code-1";
    private static final String TOKEN = "Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aEu";

    @Mock
    private RelayIdCodec relayIdCodec;

    private AuditExpressions auditExpressions;
    private InstallCode storedLink;
    private Object[] linkArguments;

    @BeforeEach
    void setUp() {
        auditExpressions = new AuditExpressions(relayIdCodec);
        storedLink = InstallCode.builder().id(CODE_ID).build();
        NewInstallerLink newLink = NewInstallerLink.builder()
                .organizationId("org-1")
                .userId("admin-1")
                .mspName("Acme IT")
                .token(TOKEN)
                .build();
        linkArguments = new Object[]{newLink};
    }

    @Test
    void issueForLink_audit_linkCreatedRecordedOnTheStoredInstallCode() throws NoSuchMethodException {
        // setup
        Method issueForLink = issueForLinkMethod();
        Audited audited = issueForLink.getAnnotation(Audited.class);

        // execution
        String evaluated = auditExpressions.evaluate(audited.targetId(), issueForLink, linkArguments, storedLink);

        // verifications
        assertThat(audited.action()).isEqualTo(AuditAction.INSTALL_LINK_CREATE);
        assertThat(evaluated).isEqualTo(CODE_ID);
    }

    @Test
    void issueForLink_audit_carriesNoDetails() throws NoSuchMethodException {
        // setup
        Method issueForLink = issueForLinkMethod();

        // execution
        Audited audited = issueForLink.getAnnotation(Audited.class);

        // verifications
        assertThat(audited.details()).isEmpty();
    }

    private static Method issueForLinkMethod() throws NoSuchMethodException {
        return InstallCodeService.class.getMethod("issueForLink", NewInstallerLink.class);
    }
}
