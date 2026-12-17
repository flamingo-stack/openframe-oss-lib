package com.openframe.api.service.installer;

import com.openframe.api.exception.InstallerLinkEmailUnavailableException;
import com.openframe.notification.mail.service.EmailService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Map;

@Component
@RequiredArgsConstructor
@Slf4j
public class InstallerLinkMailer {

    private static final String SUBJECT_SUFFIX = " wants to install OpenFrame on your computer";
    private static final String LINK_PROPERTY = "link";
    private static final String MSP_NAME_PROPERTY = "msp_name";

    private final EmailService emailService;
    private final InstallerLinkProperties installerLinkProperties;

    public void requireConfigured() {
        requireTemplateId();
    }

    public void send(String email, String link, String mspName) {
        String templateId = requireTemplateId();
        String subject = mspName + SUBJECT_SUFFIX;
        Map<String, Object> properties = Map.of(LINK_PROPERTY, link, MSP_NAME_PROPERTY, mspName);
        try {
            emailService.send(templateId, email, subject, properties);
        } catch (RuntimeException e) {
            throw new InstallerLinkEmailUnavailableException(e);
        }
    }

    private String requireTemplateId() {
        String templateId = installerLinkProperties.getEmailTemplateId();
        if (!StringUtils.hasText(templateId)) {
            log.error("Installer link not emailed, the email template is not configured");
            throw new InstallerLinkEmailUnavailableException();
        }
        return templateId;
    }
}
