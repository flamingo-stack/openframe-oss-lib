package com.openframe.api.service.installer;

import com.openframe.audit.AuditExpressions;
import com.openframe.audit.Audited;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.installer.InstallCode;
import com.openframe.data.document.installer.InstallerPlatform;
import com.openframe.graphql.relay.RelayIdCodec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Method;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(MockitoExtension.class)
class InstallCodeServiceAuditTargetTest {

    private static final String CODE = "Abcdefghijklmnopqrstuvwxyz012345";
    private static final String CODE_ID = "code-1";
    private static final Object[] ARGUMENTS = {"org-1", InstallerPlatform.WINDOWS, "admin-1", "Acme IT"};
    private static final String TOKEN = "Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aEu";
    private static final String RECIPIENT = "client@example.com";
    private static final Object[] EMAILED_LINK_ARGUMENTS = {"org-1", "admin-1", "Acme IT", TOKEN, RECIPIENT};
    private static final Object[] COPIED_LINK_ARGUMENTS = {"org-1", "admin-1", "Acme IT", TOKEN, null};

    @Mock
    private RelayIdCodec relayIdCodec;

    private AuditExpressions auditExpressions;
    private IssuedInstallCode issued;
    private InstallCode storedLink;

    @BeforeEach
    void setUp() {
        auditExpressions = new AuditExpressions(relayIdCodec);
        InstallCode installCode = InstallCode.builder().id(CODE_ID).build();
        issued = IssuedInstallCode.builder().code(CODE).installCode(installCode).build();
        storedLink = InstallCode.builder().id(CODE_ID).build();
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

    @Test
    void issueForLink_audit_linkSentRecordedOnTheStoredInstallCode() throws NoSuchMethodException {
        // setup
        Method issueForLink = issueForLinkMethod();
        Audited audited = issueForLink.getAnnotation(Audited.class);

        // execution
        String evaluated = auditExpressions.evaluate(audited.targetId(), issueForLink, EMAILED_LINK_ARGUMENTS, storedLink);

        // verifications
        assertThat(audited.action()).isEqualTo(AuditAction.INSTALL_LINK_CREATE);
        assertThat(evaluated).isEqualTo(CODE_ID);
    }

    @Test
    void issueForLink_emailedLink_auditDetailsNameTheRecipient() throws NoSuchMethodException {
        // setup
        Method issueForLink = issueForLinkMethod();
        String[] details = issueForLink.getAnnotation(Audited.class).details();

        // execution
        Map<String, Object> evaluated = auditExpressions.details(details, issueForLink, EMAILED_LINK_ARGUMENTS, storedLink);

        // verifications
        assertThat(evaluated)
                .containsEntry("emailed", true)
                .containsEntry("recipient", RECIPIENT)
                .hasSize(2);
    }

    @Test
    void issueForLink_copiedLink_auditDetailsSayItWasNotEmailed() throws NoSuchMethodException {
        // setup
        Method issueForLink = issueForLinkMethod();
        String[] details = issueForLink.getAnnotation(Audited.class).details();

        // execution
        Map<String, Object> evaluated = auditExpressions.details(details, issueForLink, COPIED_LINK_ARGUMENTS, storedLink);

        // verifications
        assertThat(evaluated)
                .containsEntry("emailed", false)
                .containsEntry("recipient", null);
    }

    @Test
    void issueForLink_auditDetails_neverCarryTheToken() throws NoSuchMethodException {
        // setup
        Method issueForLink = issueForLinkMethod();
        String[] details = issueForLink.getAnnotation(Audited.class).details();

        // execution
        Map<String, Object> evaluated = auditExpressions.details(details, issueForLink, EMAILED_LINK_ARGUMENTS, storedLink);

        // verifications
        assertThat(evaluated).doesNotContainValue(TOKEN);
    }

    private static Method issueForLinkMethod() throws NoSuchMethodException {
        return InstallCodeService.class.getMethod("issueForLink", String.class, String.class, String.class,
                String.class, String.class);
    }
}
