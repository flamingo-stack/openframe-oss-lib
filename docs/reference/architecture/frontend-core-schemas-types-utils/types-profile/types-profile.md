# Types Profile

The Types Profile module defines the shared TypeScript contracts for user profile pages and profile-related interactions in the OpenFrame frontend. It describes the profile itself, vendor favorites, vendor comments, activity history, API envelopes, component properties, and independent loading state.

The module is intentionally declarative. It contains interfaces and literal unions only; it does not fetch data, transform responses, validate input, or render UI. Consumers use these contracts to keep API clients, profile views, cards, lists, and loading indicators aligned.

**Source:** [Profile TypeScript Definitions](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/profile.ts)

## Module Responsibilities

The Types Profile module provides five related contract groups:

- **Profile identity:** `ProfileResponse` and the nested authentication and department references.
- **Vendor engagement:** `VendorInfo`, `FavoriteResponse`, and `CommentResponse`.
- **Activity history:** `ActivityResponse`, including optional vendor context and extensible metadata.
- **API envelopes:** `FavoritesApiResponse`, `CommentsApiResponse`, and `ActivitiesApiResponse`.
- **UI contracts:** component props and `ProfileLoadingState` for coordinating profile sections.

It acts as a boundary between backend-shaped data and frontend consumers. The response interfaces describe data that can be displayed, while the props interfaces describe the callbacks and state required to display or interact with that data.

## Architectural Context

The module belongs to the frontend schemas and types layer. Profile-facing components consume the interfaces, while API or query code supplies values that conform to the response contracts. The module imports `DepartmentRef` from the sibling department type definition so that department data has one shared representation rather than a profile-specific duplicate.

```mermaid
flowchart LR
    Api["Profile API Data"] --> Contracts["Types Profile Contracts"]
    Department["Department Types"] --> Contracts
    Contracts --> ProfileView["Profile View"]
    Contracts --> Favorites["Favorites UI"]
    Contracts --> Comments["Comments UI"]
    Contracts --> Activity["Activity UI"]
    Contracts --> Loading["Loading Coordination"]
```

The module does not establish a transport protocol or endpoint naming convention. It defines the shape expected after transport concerns have been handled by the consuming application.

## Domain Model

A profile is an aggregate of identity data and three activity-oriented collections: favorites, comments, and activities. Favorites and comments refer to vendors, while an activity may or may not be associated with a vendor.

```mermaid
classDiagram
    class ProfileData {
        +ProfileResponse profile
        +FavoriteResponse[] favorites
        +CommentResponse[] comments
        +ActivityResponse[] activities
    }
    class ProfileResponse {
        +string id
        +string name
        +string email
        +string profilePicture
        +string joinDate
        +AuthProvider authProvider
        +DepartmentRef department
        +string employeeId
    }
    class AuthProvider {
        +AuthProviderType type
        +string[] providers
    }
    class VendorInfo {
        +number id
        +string title
        +string slug
        +boolean isOpenSource
        +number openMSPRating
        +number avgRating
    }
    class FavoriteResponse {
        +number id
        +string createdAt
        +VendorInfo vendor
    }
    class CommentResponse {
        +string id
        +string content
        +string title
        +CommentType type
        +CommentImportance importance
        +VendorSummary vendor
        +boolean canDelete
    }
    class ActivityResponse {
        +number id
        +string type
        +string description
        +string createdAt
        +VendorActivitySummary vendor
        +Record metadata
    }
    ProfileData --> ProfileResponse
    ProfileData --> FavoriteResponse
    ProfileData --> CommentResponse
    ProfileData --> ActivityResponse
    FavoriteResponse --> VendorInfo
    CommentResponse --> VendorInfo
    ActivityResponse --> VendorInfo
    ProfileResponse --> AuthProvider
```

The diagram uses abbreviated conceptual names for nested inline object types. In the source, the authentication provider and vendor summaries for comments and activities are represented as inline object types rather than separately exported interfaces.

## Profile Identity Contract

`ProfileResponse` is the canonical user-facing profile record.

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | Stable profile identifier. |
| `name` | `string` | Display name. |
| `email` | `string` | Profile email address. |
| `profilePicture` | `string \| null` | Profile image reference, when one is available. |
| `joinDate` | `string` | Date or timestamp representing when the user joined. |
| `authProvider` | object | Authentication source and optional provider details. |
| `companyName` | `string \| null` | Associated company name. |
| `jobTitle` | `string \| null` | User's job title. |
| `isCommunityMember` | `boolean` | Whether the user is a community member. |
| `lastSignIn` | `string \| null` | Most recent sign-in value, when available. |
| `department` | `DepartmentRef \| null` | Shared department reference, when the user belongs to a department. |
| `employeeId` | `string \| null` | External or organizational employee identifier. |

### Authentication Provider

The nested `authProvider` object has a required `type` literal union:

- `google`
- `microsoft`
- `slack`
- `slack_oidc`
- `email`

It may also expose `providers`, an optional string array for additional provider information. Consumers should branch on the known `type` values rather than assuming that all authentication sources have the same display name or metadata.

Nullable fields distinguish missing profile information from required identity fields. In particular, a consumer should account for absent profile images, company or job information, sign-in timestamps, department references, and employee identifiers.

## Vendor And Engagement Contracts

### Vendor Information

`VendorInfo` is the full vendor representation used by favorites and the profile's broader vendor context.

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `number` | Vendor identifier. |
| `title` | `string` | Display title. |
| `slug` | `string` | URL-safe or lookup-oriented vendor key. |
| `description` | `string` | Vendor description. |
| `logo` | `string \| null` | Logo reference, when available. |
| `isOpenSource` | `boolean` | Whether the vendor is classified as open source. |
| `openMSPRating` | `number \| null` | OpenMSP-specific rating, when available. |
| `avgRating` | `number \| null` | Aggregate rating, when available. |
| `pricingModel` | `string \| null` | Pricing model description, when available. |
| `repository` | `string \| null` | Source repository reference, when available. |
| `githubStars` | `number \| null` | Repository star count, when available. |
| `category` | `string \| null` | Primary category, when available. |
| `subcategory` | `string \| null` | More specific category, when available. |

### Favorites

`FavoriteResponse` represents one saved vendor association. It contains a numeric favorite identifier, a `createdAt` string, and a complete `VendorInfo` object.

The complete vendor object allows a favorites grid to render useful vendor information without requiring a second type or a separate vendor lookup for every row. The optional fields in `VendorInfo` still require defensive rendering when ratings, media, classification, pricing, or repository information is absent.

### Comments

`CommentResponse` represents a user comment about a vendor. It combines free-form content with structured classification:

- `type` is either `pro` or `con`.
- `importance` is either `Critical`, `Important`, or `Nice-to-have`.
- `vendor` contains the vendor's identity, title, slug, optional logo, and optional category.
- `canDelete` tells the UI whether the current user may expose a delete action.

The comment's vendor shape is intentionally smaller than `VendorInfo`. A comment card can identify and navigate to the vendor without assuming that ratings, pricing, repository information, or descriptions were included in the comment response.

## Activity Contract

`ActivityResponse` models an event in the user's profile history.

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `number` | Activity identifier. |
| `type` | `string` | Activity category. The contract leaves categories open for future activity types. |
| `description` | `string` | Human-readable activity description. |
| `createdAt` | `string` | Activity creation date or timestamp. |
| `vendor` | object \| `null` | Optional vendor summary associated with the activity. |
| `metadata` | `Record<string, unknown>` \| `null` | Optional structured details for activity-specific rendering. |

The vendor summary includes only `id`, `title`, `slug`, and nullable `logo`. Because `type` is a general string and `metadata` is intentionally open-ended, activity renderers should use explicit handling for known activity types and provide a safe fallback for unknown types.

A null `vendor` means the activity is not tied to a vendor or that vendor context was not available. A null `metadata` means there are no additional activity-specific details.

## Aggregate And API Response Contracts

`ProfileData` is the complete profile aggregate:

- `profile` contains one `ProfileResponse`.
- `favorites` contains zero or more `FavoriteResponse` values.
- `comments` contains zero or more `CommentResponse` values.
- `activities` contains zero or more `ActivityResponse` values.

The separate API envelopes support independently loaded or paginated sections:

| Interface | Fields | Intended Use |
| --- | --- | --- |
| `FavoritesApiResponse` | `favorites`, `total` | Favorite collection and total count. |
| `CommentsApiResponse` | `comments`, `total`, `hasMore` | Comment collection with incremental loading support. |
| `ActivitiesApiResponse` | `activities`, `total` | Activity collection and total count. |

The presence of `hasMore` only on `CommentsApiResponse` signals that the comments section is designed to support an explicit continuation flow through the UI. The other response envelopes expose totals but do not define a continuation token or pagination cursor.

```mermaid
flowchart TD
    Request["Section Request"] --> Envelope["API Response Envelope"]
    Envelope --> FavoritesEnvelope["FavoritesApiResponse"]
    Envelope --> CommentsEnvelope["CommentsApiResponse"]
    Envelope --> ActivitiesEnvelope["ActivitiesApiResponse"]
    CommentsEnvelope --> More{{"More Comments?"}}
    More -->|"Yes"| LoadMore["Invoke onLoadMore"]
    More -->|"No"| Complete["Render Current Comments"]
    LoadMore --> CommentsEnvelope
```

## Component Property Contracts

The component props interfaces separate rendering data from interaction responsibilities.

### Profile Header

`ProfileHeaderProps` requires:

- `user: ProfileResponse` for identity display.
- `onEditProfile: () => void` for initiating profile editing.

The callback has no parameters and no return value contract, so the component does not dictate how editing is opened or persisted.

### Favorite Products Grid

`FavoriteProductsGridProps` requires the favorite list and a `loading` flag. `onViewAll` is optional, allowing the same grid to work as either a complete section or a preview with navigation to a larger collection.

### Comment Card

`CommentCardProps` requires one comment plus two actions:

- `onViewProduct(vendorSlug: string)` navigates to the related vendor.
- `onDeleteComment(commentId: string)` requests deletion for the selected comment.

The card receives the permission decision through `comment.canDelete`; the callback contract itself does not authorize deletion.

### Comments Section

`CommentsSectionProps` requires the current comments and a loading flag. `onLoadMore` is optional and should be supplied when the parent supports continuation based on `CommentsApiResponse.hasMore`.

### Activity Item

`ActivityItemProps` contains one `ActivityResponse`. Activity item rendering is therefore isolated from collection-level loading and total-count concerns.

## Loading Coordination

`ProfileLoadingState` keeps loading flags independent:

| Field | Controls |
| --- | --- |
| `profile` | Profile identity and header data. |
| `favorites` | Favorite products grid. |
| `comments` | Comments section and comment cards. |
| `activities` | Activity history. |

This design supports progressive rendering. A profile page can display one section while another is still loading, rather than treating the complete `ProfileData` aggregate as an all-or-nothing request.

```mermaid
stateDiagram-v2
    [*] --> LoadingProfile
    LoadingProfile --> ProfileReady: profile loaded
    LoadingProfile --> ProfileFailed: profile request failed
    ProfileReady --> LoadingFavorites: favorites requested
    ProfileReady --> LoadingComments: comments requested
    ProfileReady --> LoadingActivities: activities requested
    LoadingFavorites --> FavoritesReady: favorites loaded
    LoadingComments --> CommentsReady: comments loaded
    LoadingActivities --> ActivitiesReady: activities loaded
    CommentsReady --> LoadingComments: load more requested
    ProfileFailed --> [*]
    FavoritesReady --> [*]
    CommentsReady --> [*]
    ActivitiesReady --> [*]
```

The state diagram is conceptual rather than a runtime state machine implemented by this file. The source exposes four booleans, so consumers can combine them according to their request lifecycle and error-handling strategy.

## Data Flow Through A Profile Page

A typical consumer flow is:

1. A page or query layer obtains profile, favorites, comments, and activity data.
2. The query layer maps successful responses to the corresponding response interfaces.
3. The page stores section-specific loading flags in a `ProfileLoadingState` value.
4. `ProfileHeaderProps` receives the profile record and edit callback.
5. `FavoriteProductsGridProps`, `CommentsSectionProps`, and activity item props receive their own collections and loading state.
6. A comment card uses the vendor slug for navigation and the comment identifier for deletion.
7. If comments have more data, the parent supplies `onLoadMore` and requests the next page or batch.

```mermaid
sequenceDiagram
    participant Page as "Profile Page"
    participant Api as "Profile Data Client"
    participant Header as "Profile Header"
    participant Sections as "Profile Sections"
    Page->>Api: "Request profile sections"
    Api-->>Page: "Return typed response envelopes"
    Page->>Header: "Pass ProfileHeaderProps"
    Page->>Sections: "Pass section props and loading flags"
    Sections-->>Page: "Request more comments when available"
    Page->>Api: "Request next comment batch"
    Api-->>Page: "Return CommentsApiResponse"
    Page->>Sections: "Render updated comments"
```

## Type Safety And Consumer Guidance

- Treat all nullable fields as legitimate states, not exceptional cases.
- Use the literal unions for authentication provider, comment type, and comment importance to keep conditional rendering exhaustive.
- Do not assume that `ActivityResponse.type` has a fixed finite set; unknown activity types are valid according to the current contract.
- Treat `metadata` as untrusted, activity-specific data and narrow its contents before use.
- Use `vendor.slug` for vendor navigation because the component callback explicitly accepts a slug.
- Use `comment.canDelete` to control delete affordances, while leaving authorization enforcement to the backend or application service.
- Keep section loading independent so that one slow or failed request does not require hiding unrelated profile content.
- Preserve the distinction between full `VendorInfo` and the smaller inline vendor summaries used by comments and activities.

## Boundaries And Non-Responsibilities

The Types Profile module does not define:

- HTTP methods, URLs, query parameters, pagination cursors, or retry behavior.
- Date parsing or formatting rules for `joinDate`, `createdAt`, and `lastSignIn`.
- Authentication or authorization enforcement.
- Profile edit request payloads or mutation responses.
- Vendor detail-page behavior.
- Activity-type-specific metadata schemas.
- UI styling, layout, or component implementations.

Those concerns belong to the consuming application and its API, service, or presentation layers. This module's role is to provide stable, reusable compile-time contracts across those layers.

## Maintenance Considerations

When extending the profile domain:

1. Add fields to the narrowest appropriate interface rather than duplicating a shape in a component.
2. Prefer a literal union when the set of values is controlled and stable, as with authentication providers and comment classification.
3. Keep optional or nullable fields aligned with the API's distinction between absent, unknown, and empty data.
4. Update all consumers when changing identifiers or callback signatures, especially `vendor.slug` and comment IDs.
5. Preserve independent loading flags unless the page lifecycle is intentionally changed to an aggregate request.
6. Add an explicit type for activity metadata only when the activity contract becomes stable enough to support shared rendering.

## Summary

Types Profile is the shared type boundary for profile identity, vendor engagement, activity history, API envelopes, profile components, and section-level loading. Its small set of focused interfaces supports both aggregate profile pages and independently fetched sections, while nullable values, literal unions, and callback contracts make important UI states explicit without embedding transport or presentation logic.
