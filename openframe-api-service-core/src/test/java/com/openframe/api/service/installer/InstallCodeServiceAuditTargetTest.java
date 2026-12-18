package com.openframe.api.service.installer;

import com.openframe.audit.AuditExpressions;
import com.openframe.audit.Audited;
import com.openframe.audit.DetailExpression;
import com.openframe.data.document.audit.AuditAction;
import com.openframe.data.document.installer.InstallCode;
import com.openframe.graphql.relay.RelayIdCodec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(MockitoExtension.class)
class InstallCodeServiceAuditTargetTest {

    private static final String CODE_ID = "code-1";
    private static final String TOKEN = "Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aEu";
    private static final String RECIPIENT = "client@example.com";

    @Mock
    private RelayIdCodec relayIdCodec;

    private AuditExpressions auditExpressions;
    private InstallCode storedLink;
    private Object[] emailedLinkArguments;
    private Object[] copiedLinkArguments;

    @BeforeEach
    void setUp() {
        auditExpressions = new AuditExpressions(relayIdCodec);
        storedLink = InstallCode.builder().id(CODE_ID).build();
        NewInstallerLink emailedLink = NewInstallerLink.builder()
                .organizationId("org-1")
                .userId("admin-1")
                .mspName("Acme IT")
                .token(TOKEN)
                .recipient(RECIPIENT)
                .build();
        NewInstallerLink copiedLink = NewInstallerLink.builder()
                .organizationId("org-1")
                .userId("admin-1")
                .mspName("Acme IT")
                .token(TOKEN)
                .build();
        emailedLinkArguments = new Object[]{emailedLink};
        copiedLinkArguments = new Object[]{copiedLink};
    }

    @Test
    void issueForLink_audit_linkSentRecordedOnTheStoredInstallCode() throws NoSuchMethodException {
        // setup
        Method issueForLink = issueForLinkMethod();
        Audited audited = issueForLink.getAnnotation(Audited.class);

        // execution
        String evaluated = auditExpressions.evaluate(audited.targetId(), issueForLink, emailedLinkArguments, storedLink);

        // verifications
        assertThat(audited.action()).isEqualTo(AuditAction.INSTALL_LINK_CREATE);
        assertThat(evaluated).isEqualTo(CODE_ID);
    }

    @Test
    void issueForLink_emailedLink_auditDetailsNameTheRecipient() throws NoSuchMethodException {
        // setup
        Method issueForLink = issueForLinkMethod();
        List<DetailExpression> details = DetailExpression.allOf(issueForLink.getAnnotation(Audited.class));

        // execution
        Map<String, Object> evaluated = auditExpressions.details(details, issueForLink, emailedLinkArguments, storedLink);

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
        List<DetailExpression> details = DetailExpression.allOf(issueForLink.getAnnotation(Audited.class));

        // execution
        Map<String, Object> evaluated = auditExpressions.details(details, issueForLink, copiedLinkArguments, storedLink);

        // verifications
        assertThat(evaluated)
                .containsEntry("emailed", false)
                .containsEntry("recipient", null);
    }

    @Test
    void issueForLink_auditDetails_neverCarryTheToken() throws NoSuchMethodException {
        // setup
        Method issueForLink = issueForLinkMethod();
        List<DetailExpression> details = DetailExpression.allOf(issueForLink.getAnnotation(Audited.class));

        // execution
        Map<String, Object> evaluated = auditExpressions.details(details, issueForLink, emailedLinkArguments, storedLink);

        // verifications
        assertThat(evaluated).doesNotContainValue(TOKEN);
    }

    private static Method issueForLinkMethod() throws NoSuchMethodException {
        return InstallCodeService.class.getMethod("issueForLink", NewInstallerLink.class);
    }
}
