# Notification Mail

The Notification Mail module provides the email-delivery implementations used by OpenFrame notification workflows. It exposes a provider-neutral `EmailService` implementation through Spring-managed services and selects the active provider from the `openframe.mail.provider` property.

The module supports two delivery modes:

- **SMTP**, the default, for plain-text invitation, password-reset, ownership-transfer, and account-deletion messages.
- **HubSpot API**, selected explicitly with `openframe.mail.provider=hubspot-api`, for template-based delivery, email verification, download links, and provider-managed message content.

The module is published as `com.openframe.oss:openframe-notification-mail` at version `7.3.41`.

## Architecture Overview

Provider selection is exclusive: Spring creates `SmtpEmailService` when the provider is `smtp` or when the property is absent, and creates `HubspotApiEmailService` when the provider is `hubspot-api`. Both services implement the same `EmailService` contract, allowing callers to remain independent of the transport.

```mermaid
flowchart TD
    Caller["Notification workflow"] --> Contract["EmailService contract"]
    Contract --> Selection{{"Configured provider?"}}
    Selection -->|"smtp or missing"| Smtp["SmtpEmailService"]
    Selection -->|"hubspot-api"| Hubspot["HubspotApiEmailService"]
    Smtp --> JavaMail["Spring JavaMailSender"]
    Hubspot --> WebClient["Spring WebClient"]
    JavaMail --> SMTP["SMTP server"]
    WebClient --> HubSpot["HubSpot marketing API"]
```

## Provider Implementations

The provider-specific behavior is documented in the following implementation modules:

- [SMTP Provider](smtp-provider.md) describes default provider activation, plain-text message construction, supported operations, and explicit SMTP limitations.
- [HubSpot API Provider](hubspot-api-provider.md) describes template selection, link properties, authenticated single-send requests, and response handling.

## Supported Operations

| Operation | SMTP | HubSpot API |
|---|---:|---:|
| Invitation email | Supported | Supported |
| Password-reset email | Supported | Supported |
| Email-verification email | Not supported | Supported |
| Ownership-transfer email | Supported | Supported |
| Account-deleted email | Supported | Supported |
| Download-link email | Not supported | Supported |
| Generic templated `send` operation | Provider contract method, not implemented directly | Supported |

## Message Flow

Invitation and password-reset messages expand configured link templates before delivery. HubSpot sends the resulting link as a template property, while SMTP embeds it in a plain-text body. HubSpot verification and download-link messages use provider-specific template properties; SMTP rejects those operations explicitly rather than silently dropping them.

```mermaid
sequenceDiagram
    participant Workflow as "Notification workflow"
    participant Service as "Selected email service"
    participant Provider as "Email provider"

    Workflow->>Service: Request email with recipient and token
    Service->>Service: Expand configured link template when required
    Service->>Provider: Send plain text or template payload
    Provider-->>Service: Delivery response
    Service-->>Workflow: Complete or raise delivery error
```

## Configuration Concepts

The implementations consume these configuration groups:

- `openframe.mail.provider`: Selects `smtp` or `hubspot-api`; omission selects SMTP.
- `openframe.invitations.link-template`: Invitation URL template containing `{id}`.
- `openframe.password-reset.link-template`: Password-reset URL template containing `{token}`.
- `openframe.email-verify.link-template`: Email-verification URL template containing `{token}`; used by HubSpot.
- `openframe.mail.from`: HubSpot sender address.
- `openframe.mail.reply-to`: Optional HubSpot reply-to address. SMTP does not read this property.
- `openframe.mail.hubspot.*`: HubSpot access token, API base URL, and template identifiers for each supported message type.

SMTP transport settings are supplied to Spring Mail through the application's standard mail configuration. This module does not define those transport properties itself.

## Failure and Security Behavior

SMTP propagates failures from `JavaMailSender`. Unsupported SMTP operations fail with `UnsupportedOperationException`, making provider misconfiguration visible to the caller.

HubSpot performs a blocking WebClient request. A successful 2xx response completes delivery; any other response is converted into an `IllegalStateException` containing the HTTP status and response body. Debug logging deliberately omits payload data because payloads may contain recipients and working reset links. Informational logs identify the delivery operation without logging message content.

## Extension Notes

To add another provider, implement the shared `EmailService` contract, register it as a Spring service, and make activation mutually exclusive with the existing `@ConditionalOnProperty` conditions. Preserve the operation-specific capability differences and avoid logging tokens or rendered links.

## Source Components

The module consists of two provider implementations:

- `HubspotApiEmailService`, which builds HubSpot single-send requests with template IDs and custom properties.
- `SmtpEmailService`, which creates plain-text `SimpleMailMessage` instances through `JavaMailSender`.
