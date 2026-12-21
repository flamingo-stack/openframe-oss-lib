package com.openframe.api.service.installer;

import com.openframe.api.exception.InstallerLinkEmailUnavailableException;
import com.openframe.core.exception.ErrorCode;
import com.openframe.notification.mail.service.EmailService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class InstallerLinkMailerTest {

    private static final String TEMPLATE_ID = "123456789";
    private static final String EMAIL = "client@example.com";
    private static final String LINK = "https://acme.openframe.ai/install/?token=Xq7KpL2mN9vR4tYw8ZcB1dFg6HjS3aEu";
    private static final String MSP_NAME = "Acme IT";
    private static final String SUBJECT = "Acme IT wants to install OpenFrame on your computer";
    private static final Map<String, Object> PROPERTIES = Map.of("link", LINK, "msp_name", MSP_NAME);
    private static final String UNAVAILABLE = "The email could not be sent. Copy the link instead.";

    @Mock
    private EmailService emailService;
    @Spy
    private InstallerLinkProperties properties = new InstallerLinkProperties();

    @InjectMocks
    private InstallerLinkMailer mailer;

    @Test
    void send_templateConfigured_sendsTheTemplateWithTheLinkAndTheName() {
        // setup
        properties.setEmailTemplateId(TEMPLATE_ID);

        // execution
        mailer.send(EMAIL, LINK, MSP_NAME);

        // verifications
        verify(emailService).send(TEMPLATE_ID, EMAIL, SUBJECT, PROPERTIES);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void send_noTemplateConfigured_throwsUnavailableWithoutSending(String templateId) {
        // setup
        properties.setEmailTemplateId(templateId);

        // execution
        InstallerLinkEmailUnavailableException ex = assertThrows(InstallerLinkEmailUnavailableException.class,
                () -> mailer.send(EMAIL, LINK, MSP_NAME));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(UNAVAILABLE);
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INSTALLER_LINK_EMAIL_UNAVAILABLE);
        assertThat(ex.getHttpStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        verifyNoInteractions(emailService);
    }

    @Test
    void requireConfigured_templateConfigured_passesWithoutSending() {
        // setup
        properties.setEmailTemplateId(TEMPLATE_ID);

        // execution
        mailer.requireConfigured();

        // verifications
        verifyNoInteractions(emailService);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    void requireConfigured_noTemplateConfigured_throwsUnavailable(String templateId) {
        // setup
        properties.setEmailTemplateId(templateId);

        // execution
        InstallerLinkEmailUnavailableException ex = assertThrows(InstallerLinkEmailUnavailableException.class,
                () -> mailer.requireConfigured());

        // verifications
        assertThat(ex.getMessage()).isEqualTo(UNAVAILABLE);
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INSTALLER_LINK_EMAIL_UNAVAILABLE);
        verifyNoInteractions(emailService);
    }

    @Test
    void send_providerFails_throwsUnavailableCarryingTheCause() {
        // setup
        properties.setEmailTemplateId(TEMPLATE_ID);
        doThrow(new IllegalStateException("HubSpot answered 500"))
                .when(emailService).send(TEMPLATE_ID, EMAIL, SUBJECT, PROPERTIES);

        // execution
        InstallerLinkEmailUnavailableException ex = assertThrows(InstallerLinkEmailUnavailableException.class,
                () -> mailer.send(EMAIL, LINK, MSP_NAME));

        // verifications
        assertThat(ex.getMessage()).isEqualTo(UNAVAILABLE);
        assertThat(ex.getCause()).hasMessage("HubSpot answered 500");
    }

    @Test
    void send_providerWithoutTemplates_throwsUnavailable() {
        // setup
        properties.setEmailTemplateId(TEMPLATE_ID);
        doThrow(new UnsupportedOperationException("Templated email is not supported by SmtpEmailService"))
                .when(emailService).send(TEMPLATE_ID, EMAIL, SUBJECT, PROPERTIES);

        // execution
        InstallerLinkEmailUnavailableException ex = assertThrows(InstallerLinkEmailUnavailableException.class,
                () -> mailer.send(EMAIL, LINK, MSP_NAME));

        // verifications
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.INSTALLER_LINK_EMAIL_UNAVAILABLE);
    }
}
