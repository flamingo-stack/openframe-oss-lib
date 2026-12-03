# Notification Mail

## Overview

The Notification Mail module provides the outbound email implementations used by OpenFrame. It exposes a common `EmailService` contract through two Spring services:

- `SmtpEmailService` sends simple plain-text messages through Spring's `JavaMailSender`.
- `HubspotApiEmailService` sends transactional messages through the HubSpot Marketing API using configured email templates.

The active implementation is selected by the `openframe.mail.provider` property. SMTP is the default when the property is absent, while HubSpot is enabled explicitly with `hubspot-api`.

The module is published as the Maven artifact `com.openframe.oss:openframe-notification-mail` at version `7.3.41`. It is consumed by the OpenFrame OSS Tenant application, which pins version `7.0.11` according to the repository ecosystem metadata.

## Module Boundaries

Notification Mail is an adapter layer. It does not create invitation, password-reset, verification, ownership, deletion, or download events itself. Callers provide the destination address and any identifier or token needed to construct a message. The selected adapter then translates that request into either an SMTP message or a HubSpot API payload.

The module depends conceptually on the notification service layer for the `EmailService` contract and on application configuration for provider selection, message templates, credentials, and endpoint details. Those dependencies are outside the two core implementation files documented here.

## Architecture Overview

```mermaid
flowchart LR
    Caller["OpenFrame caller"] --> Contract["EmailService contract"]
    Contract --> Selection{{"openframe.mail.provider"}}
    Selection -->|"smtp or missing"| SMTP["SmtpEmailService"]
    Selection -->|"hubspot-api"| HubSpot["HubspotApiEmailService"]
    SMTP --> MailSender["Spring JavaMailSender"]
    MailSender --> SMTPServer["Configured SMTP server"]
    HubSpot --> WebClient["Spring WebClient"]
    WebClient --> HubSpotAPI["HubSpot single-send API"]
```

Both implementations are Spring `@Service` beans and are guarded with `@ConditionalOnProperty`. This prevents both providers from being active at the same time under normal configuration:

| Provider value | Active service | Delivery mechanism | Default status |
|---|---|---|---|
| `smtp` | `SmtpEmailService` | `JavaMailSender` and `SimpleMailMessage` | Active when omitted |
| `hubspot-api` | `HubspotApiEmailService` | `WebClient` and HubSpot Marketing API | Opt-in |

## Supported Email Operations

The provider implementations cover the following operations:

| Operation | SMTP | HubSpot API | Data used |
|---|---:|---:|---|
| Invitation | Supported | Supported | Invitation identifier substituted into a link template |
| Password reset | Supported | Supported | Reset token substituted into a link template |
| Email verification | Not supported | Supported | Verification token substituted into a link template |
| Ownership transfer | Supported | Supported | Recipient address only |
| Account deletion | Supported | Supported | Recipient address only |
| Download link | Not supported | Supported | Download identifier sent as a template property |
| Generic templated send | Not exposed by the SMTP implementation | Supported through the HubSpot implementation | Template identifier and custom properties |

Unsupported SMTP operations fail immediately with `UnsupportedOperationException`. They do not silently fall back to another provider.

## Provider Selection And Lifecycle

At application startup, Spring evaluates the provider property:

1. If `openframe.mail.provider` is absent or equals `smtp`, Spring registers `SmtpEmailService`.
2. If it equals `hubspot-api`, Spring registers `HubspotApiEmailService`.
3. Other values do not match either conditional service and therefore require application-level configuration correction.
4. For HubSpot, the service creates a `WebClient` in a `@PostConstruct` method using the configured base URL.
5. For SMTP, Spring injects the configured `JavaMailSender` implementation.

```mermaid
flowchart TD
    Start["Application starts"] --> ReadConfig["Read mail provider property"]
    ReadConfig --> IsHubSpot{{"Provider is hubspot-api?"}}
    IsHubSpot -->|"Yes"| CreateHubSpot["Create HubspotApiEmailService"]
    IsHubSpot -->|"No"| IsSMTP{{"Provider is smtp or missing?"}}
    IsSMTP -->|"Yes"| CreateSMTP["Create SmtpEmailService"]
    IsSMTP -->|"No"| ConfigurationError["No matching mail provider bean"]
    CreateHubSpot --> Initialize["Initialize delivery client"]
    CreateSMTP --> Ready["Ready for email requests"]
    Initialize --> Ready
```

## Smtp Email Service

`SmtpEmailService` is the default adapter and uses Spring's `JavaMailSender`. It builds `SimpleMailMessage` instances with a recipient, subject, and plain-text body, then delegates delivery to `mailSender.send`.

### Configuration Inputs

The implementation reads these link templates:

| Property | Purpose | Placeholder |
|---|---|---|
| `openframe.invitations.link-template` | Base URL for invitation messages | `{id}` |
| `openframe.password-reset.link-template` | Base URL for password reset messages | `{token}` |

The implementation does not read a sender address directly. Sender behavior is therefore delegated to the configured JavaMail and SMTP infrastructure.

### Message Construction

Invitation and password-reset messages replace their respective placeholders using `String.replace`. The resulting URL is embedded in a plain-text message. Ownership-transfer and account-deletion messages use fixed plain-text content.

SMTP delivery follows this flow:

```mermaid
sequenceDiagram
    participant Caller
    participant SMTPService as "SmtpEmailService"
    participant Sender as "JavaMailSender"
    participant SMTP as "SMTP server"

    Caller->>SMTPService: Send operation with address and token
    SMTPService->>SMTPService: Build link and plain-text message
    SMTPService->>Sender: Send SimpleMailMessage
    Sender->>SMTP: Submit message
    SMTP-->>Sender: Delivery result
    Sender-->>SMTPService: Return or throw
    SMTPService-->>Caller: Complete or propagate failure
```

### SMTP Limitations

- Email verification is deliberately unsupported because the implementation throws an `UnsupportedOperationException` and instructs operators to use HubSpot.
- Download-link email is likewise unsupported through SMTP.
- The SMTP implementation sends plain text only; it does not select remote templates or attach custom properties.
- The implementation does not catch or translate mail-sender exceptions, so delivery failures propagate to the caller.

## Hubspot API Email Service

`HubspotApiEmailService` is selected when `openframe.mail.provider=hubspot-api`. It uses a Spring `WebClient` to call HubSpot's Marketing API single-send endpoint.

### Configuration Inputs

| Property | Purpose |
|---|---|
| `openframe.mail.from` | Sender address placed in the API message |
| `openframe.invitations.link-template` | Invitation URL template |
| `openframe.password-reset.link-template` | Password-reset URL template |
| `openframe.email-verify.link-template` | Email-verification URL template |
| `openframe.mail.hubspot.access-token` | Bearer token for HubSpot authentication |
| `openframe.mail.hubspot.base-url` | Base URL used to construct the WebClient |
| `openframe.mail.hubspot.invitation-email-id` | HubSpot invitation template identifier |
| `openframe.mail.hubspot.reset-email-id` | HubSpot password-reset template identifier |
| `openframe.mail.hubspot.verify-email-id` | HubSpot email-verification template identifier |
| `openframe.mail.hubspot.owner-transfer-email-id` | HubSpot ownership-transfer template identifier |
| `openframe.mail.hubspot.delete-account-email-id` | HubSpot account-deletion template identifier |
| `openframe.mail.hubspot.download-link-email-id` | HubSpot download-link template identifier |

The template identifier properties default to an empty string when omitted. Operators should configure all identifiers for operations that can be invoked in the deployed application.

### Request Shape

Each HubSpot request is posted to `/marketing/v4/email/single-send` with a bearer authorization header and JSON content type. The payload contains:

- `emailId`: the configured HubSpot template identifier.
- `message.to`: the recipient address.
- `message.from`: the configured sender address.
- `message.subject`: the operation-specific subject.
- `customProperties`: template values such as `link` or `download_id`.

```text
{
  "emailId": "configured-template-id",
  "message": {
    "to": "recipient@example.com",
    "from": "configured-sender@example.com",
    "subject": "Reset your OpenFrame password"
  },
  "customProperties": {
    "link": "configured-reset-link"
  }
}
```

The example shows the payload shape only. The actual endpoint, credentials, recipient, and links come from runtime configuration and method arguments.

### HubSpot Delivery Flow

```mermaid
sequenceDiagram
    participant Caller
    participant HubSpotService as "HubspotApiEmailService"
    participant API as "HubSpot API"

    Caller->>HubSpotService: Send operation
    HubSpotService->>HubSpotService: Resolve template and custom properties
    HubSpotService->>API: POST single-send with bearer token
    API-->>HubSpotService: 2xx response
    HubSpotService->>HubSpotService: Release response body
    HubSpotService-->>Caller: Complete after blocking response
```

For a non-2xx response, the service reads the response body when available and raises an `IllegalStateException` containing the status and body. The call uses `block`, so the public `void` methods complete only after the API exchange succeeds or fails.

### HubSpot Operation Mapping

| Method | Template identifier | Subject | Custom properties |
|---|---|---|---|
| `sendInvitationEmail` | `invitation-email-id` | `You’re invited to join Flamingo Workspace` | `link` |
| `sendPasswordResetEmail` | `reset-email-id` | `Reset your OpenFrame password` | `link` |
| `sendEmailVerificationEmail` | `verify-email-id` | `Verify your email and continue` | `link` |
| `sendOwnershipTransferEmail` | `owner-transfer-email-id` | `You're now the owner` | None |
| `sendAccountDeletedEmail` | `delete-account-email-id` | `Your account has been deleted` | None |
| `sendDownloadLinkEmail` | `download-link-email-id` | `Your OpenFrame download link` | `download_id` |
| `send` | Caller-provided template ID | Caller-provided subject | Caller-provided map |

## Security And Observability

The HubSpot implementation adds the access token as a bearer header and sends recipient addresses and links to the configured provider. The source intentionally avoids logging the request payload because it can contain recipient data and working password-reset links. Debug logs identify the operation and template identifier, while successful requests produce an informational log.

SMTP logs the subject and recipient after handing the message to `JavaMailSender`. SMTP credentials and provider-specific transport details remain within the Spring mail configuration.

Operational considerations:

- Protect `openframe.mail.hubspot.access-token` as a secret.
- Treat invitation, reset, and verification link templates as security-sensitive configuration.
- Ensure template identifiers correspond to the intended HubSpot content and environment.
- Monitor provider exceptions because neither implementation retries failed sends locally.
- Avoid placing sensitive tokens in application logs or diagnostic payload dumps.

## Failure Behavior

| Condition | SMTP behavior | HubSpot behavior |
|---|---|---|
| Provider is not configured | SMTP becomes active | HubSpot is inactive |
| Link template is empty | Sends a message containing the resulting empty or partial link | Sends the generated custom property as configured |
| Mail provider rejects the message | `JavaMailSender` exception propagates | `IllegalStateException` is raised for non-2xx responses |
| Network failure | Exception from JavaMail infrastructure propagates | WebClient or blocking exchange exception propagates |
| Unsupported operation | Throws `UnsupportedOperationException` where noted | Sends through its configured template |
| Missing template identifier | Depends on provider validation | Request is sent with the configured value, including an empty value if unset |

## Integration Guidance

When embedding Notification Mail in an application:

1. Include the `com.openframe.oss:openframe-notification-mail` artifact at the version compatible with the host application.
2. Choose one provider with `openframe.mail.provider`.
3. Configure every link template required by the selected email operations.
4. For SMTP, configure Spring Mail and verify that the host environment can reach its SMTP server.
5. For HubSpot, configure the base URL, access token, sender address, and operation-specific template identifiers.
6. Exercise each enabled operation in a non-production environment, including failure responses and unsupported SMTP operations.

The module does not define HTTP endpoints, persistence models, message queues, or retry schedulers. Those concerns belong to the calling application and its surrounding OpenFrame modules.

## Component Reference

### HubspotApiEmailService

`HubspotApiEmailService` is the HubSpot-backed `EmailService` implementation. Its responsibilities are provider activation, WebClient initialization, link substitution, payload construction, authorization, response validation, and safe operational logging.

### SmtpEmailService

`SmtpEmailService` is the default SMTP-backed `EmailService` implementation. Its responsibilities are provider activation, plain-text message construction, link substitution for supported operations, delegation to `JavaMailSender`, and success logging.

## Related Module Context

The Notification Mail module is the delivery-specific companion to the broader notification subsystem. The notification subsystem defines notification abstractions and event handling, while Notification Mail supplies email transport implementations. The data, API, authorization, and tenant services listed in the module tree may invoke these implementations through the shared contract, but their documentation is not generated in this module file.
