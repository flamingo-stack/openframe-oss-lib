# SMTP Provider

The SMTP Provider is the SMTP-backed implementation of OpenFrame's `EmailService` contract. It converts invitation, password-reset, ownership-transfer, and account-deletion events into plain-text messages and delegates delivery to Spring's `JavaMailSender`.

The provider is selected by default when `openframe.mail.provider` is absent or set to `smtp`. Email verification and download-link messages are deliberately unavailable through this provider; callers must select the HubSpot API provider for those capabilities.

## Purpose and Scope

The SMTP Provider has a deliberately small responsibility boundary:

- Resolve invitation and password-reset URL templates with one-time tokens.
- Build plain-text subject and body content for supported account notifications.
- Pass the completed message to `JavaMailSender`.
- Log a successful send with the subject and recipient.
- Reject notification types that require provider-managed templates or download-link data.

SMTP transport configuration, connection management, retries, authentication, and delivery status are provided by the surrounding Spring mail configuration and the JavaMail implementation. They are not implemented in `SmtpEmailService`.

## Module Position

The module is a child of the notification-mail module. Both the Smtp Provider and the HubSpot API provider implement the same `EmailService` interface, allowing application code to depend on the contract rather than a delivery mechanism.

```mermaid
flowchart LR
    Caller["Notification Caller"] --> Contract["EmailService Contract"]
    Contract --> Selection{{"Provider selected?"}}
    Selection -->|"smtp or missing"| Smtp["Smtp Provider"]
    Selection -->|"hubspot-api"| Hubspot["HubSpot API Provider"]
    Smtp --> MailSender["JavaMailSender"]
    MailSender --> SmtpServer["Configured SMTP Server"]
    Hubspot --> HubspotApi["HubSpot Email API"]
```

The HubSpot API provider is shown for context only. Its template-based behavior and API transport are separate from the Smtp Provider.

## Architecture Overview

`SmtpEmailService` is a Spring service with constructor-injected transport and field-injected URL templates:

- `@Service` registers the implementation as a Spring bean.
- `@RequiredArgsConstructor` generates a constructor for the final `JavaMailSender` dependency.
- `@ConditionalOnProperty` activates the bean only for the SMTP provider mode, while `matchIfMissing = true` makes SMTP the default.
- `@Value` reads the invitation and password-reset link templates.
- `SimpleMailMessage` represents each outbound plain-text message.
- `@Slf4j` supplies the success logger.

```mermaid
classDiagram
    class EmailService {
        <<interface>>
        +sendInvitationEmail(toEmail, acceptToken)
        +sendPasswordResetEmail(toEmail, resetToken)
        +sendEmailVerificationEmail(toEmail, verifyToken)
        +sendOwnershipTransferEmail(toEmail)
        +sendAccountDeletedEmail(toEmail)
        +sendDownloadLinkEmail(toEmail, downloadId)
        +send(templateId, toEmail, subject, properties)
    }

    class SmtpEmailService {
        -JavaMailSender mailSender
        -String linkTemplate
        -String resetLinkTemplate
        +sendInvitationEmail(toEmail, acceptToken)
        +sendPasswordResetEmail(toEmail, resetToken)
        +sendEmailVerificationEmail(toEmail, verifyToken)
        +sendOwnershipTransferEmail(toEmail)
        +sendAccountDeletedEmail(toEmail)
        +sendDownloadLinkEmail(toEmail, downloadId)
        -sendPlainText(toEmail, subject, body)
    }

    class JavaMailSender {
        <<Spring Mail Transport>>
        +send(SimpleMailMessage)
    }

    EmailService <|.. SmtpEmailService
    SmtpEmailService --> JavaMailSender
```

## Provider Activation

The bean is active under either of these conditions:

| Condition | Result |
| --- | --- |
| `openframe.mail.provider=smtp` | The Smtp Provider is selected. |
| `openframe.mail.provider` is absent | The Smtp Provider is selected because SMTP matches by default. |
| `openframe.mail.provider=hubspot-api` | The Smtp Provider is not created; the HubSpot API provider is selected instead. |
| Any other explicit value | This class is not selected by its condition. |

The class does not create or configure `JavaMailSender`. A compatible bean must be available in the Spring application context for the service to send successfully.

## Configuration Inputs

The service directly reads two application properties:

| Property | Use | Token placeholder |
| --- | --- | --- |
| `openframe.invitations.link-template` | Base URL used in invitation messages | `{id}` is replaced by `acceptToken` |
| `openframe.password-reset.link-template` | Base URL used in password-reset messages | `{token}` is replaced by `resetToken` |

Both properties default to an empty string when absent. The implementation performs a literal `String.replace`, so the configured template should contain the corresponding placeholder and should already include the complete destination URL expected by recipients.

SMTP host, port, credentials, TLS behavior, sender identity, and related transport settings are not read in this class. Configure those through the application's Spring mail setup.

## Supported Email Operations

### Invitation Email

`sendInvitationEmail` replaces `{id}` in `openframe.invitations.link-template` with the supplied acceptance token. It sends the following plain-text message:

- Subject: `You're invited to OpenFrame`
- Body: A greeting, registration link, and instruction to ignore the message if it was unexpected.

The acceptance token is used to construct the link and is not included in the success log.

### Password Reset Email

`sendPasswordResetEmail` replaces `{token}` in `openframe.password-reset.link-template` with the supplied reset token. It sends:

- Subject: `Reset your OpenFrame password`
- Body: A password-reset explanation, link, and instruction to ignore the message if it was not requested.

The reset token is embedded only in the message body. The logging statement records the subject and recipient, not the body or generated link.

### Ownership Transfer Email

`sendOwnershipTransferEmail` sends a fixed plain-text notification:

- Subject: `You're now the owner of your OpenFrame organization`
- Body: Confirms that organization ownership was transferred and that the recipient has full owner access.

No URL template or token is required.

### Account Deleted Email

`sendAccountDeletedEmail` sends a fixed plain-text notification:

- Subject: `Your OpenFrame account has been deleted`
- Body: Confirms deletion and directs the recipient to contact the organization administrator if the deletion was unexpected.

No URL template or token is required.

## Unsupported Operations

The following interface methods intentionally throw `UnsupportedOperationException`:

| Operation | Reason exposed by the implementation |
| --- | --- |
| `sendEmailVerificationEmail` | Email verification via SMTP is not supported; use the HubSpot provider. |
| `sendDownloadLinkEmail` | Download-link email via SMTP is not supported; use the HubSpot provider. |

These failures are explicit rather than silent. Callers should select the HubSpot API provider when workflows require email verification or a download-link notification.

The default templated `EmailService.send` method is also not overridden by `SmtpEmailService`; therefore, the interface default throws `UnsupportedOperationException` for provider-template sends.

## Message Construction and Delivery

All supported operations converge on the private `sendPlainText` method. The method creates a `SimpleMailMessage`, sets its recipient, subject, and body, and invokes `JavaMailSender.send`.

```mermaid
flowchart TD
    Start["Notification method called"] --> Build["Build subject and plain-text body"]
    Build --> Template{{"Template-based message?"}}
    Template -->|"Invitation"| Invitation["Replace {id} with acceptance token"]
    Template -->|"Password reset"| Reset["Replace {token} with reset token"]
    Template -->|"Fixed content"| Fixed["Use ownership or deletion text"]
    Invitation --> Message["Create SimpleMailMessage"]
    Reset --> Message
    Fixed --> Message
    Message --> Fields["Set recipient, subject, and text"]
    Fields --> Send["JavaMailSender.send"]
    Send --> Log["Log subject and recipient"]
    Log --> End["Delivery request complete"]
```

The service does not catch transport exceptions. If `JavaMailSender.send` fails, the exception propagates to the caller and the success log statement is not reached.

## Data and Security Considerations

- Invitation and password-reset tokens are inserted into URLs and therefore become part of the outbound message body.
- Tokens are not written in the success log; only the subject and recipient are logged.
- Recipients and message contents are passed to the underlying mail transport, so SMTP transport security and provider-side retention must be configured appropriately.
- The service does not validate recipient addresses, template contents, token formats, or placeholder presence.
- If a template omits its expected placeholder, the token is not inserted. If the template is empty, the resulting link is empty.
- Plain-text formatting avoids HTML rendering concerns but does not itself protect links or message contents from interception.

## Operational Behavior

A successful call means that `JavaMailSender` accepted the message for transport. It does not establish that the recipient's mail server accepted the message or that the recipient received it.

The success log uses the following information:

- The fixed subject for the notification.
- The destination email address.

The implementation does not add retry logic, queueing, timeout handling, delivery callbacks, or provider-specific error translation. Those concerns belong to the mail transport and application-level orchestration.

## Extension and Maintenance Guidance

When changing this module:

1. Preserve the `EmailService` contract so callers can continue to switch providers through configuration.
2. Keep token values out of logs and exception messages where possible.
3. Add a new property only when the SMTP implementation genuinely needs provider-independent configuration; provider-specific templates belong in the selected provider.
4. Decide explicitly whether a new notification can be represented as plain text before implementing it here.
5. Keep unsupported operations explicit if SMTP cannot provide the required workflow semantics.
6. Ensure a `JavaMailSender` bean and valid Spring mail configuration exist in the application that enables this provider.

## Source Reference

Implementation source: [SmtpEmailService.java](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-notification-mail/src/main/java/com/openframe/notification/mail/service/SmtpEmailService.java)
