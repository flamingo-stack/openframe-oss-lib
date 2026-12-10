package com.openframe.notification.mail.service;

import java.util.Map;

public interface EmailService {
    /**
     * @param acceptToken the secret the invitation is accepted with; it fills the link template's {@code {id}}
     *                    and must reach nobody but the invitee, so it is never logged
     */
    void sendInvitationEmail(String toEmail, String acceptToken);

    void sendPasswordResetEmail(String toEmail, String resetToken);

    void sendEmailVerificationEmail(String toEmail, String verifyToken);

    void sendOwnershipTransferEmail(String toEmail);

    void sendAccountDeletedEmail(String toEmail);

    void sendDownloadLinkEmail(String toEmail, String downloadId);

    /** Sends a provider template by id; providers without templates do not support it. */
    default void send(String templateId, String toEmail, String subject, Map<String, Object> properties) {
        throw new UnsupportedOperationException("Templated email is not supported by " + getClass().getSimpleName());
    }
}


