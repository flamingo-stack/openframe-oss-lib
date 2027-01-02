# Types Profile

The Types Profile module defines the TypeScript contracts used by OpenFrame's profile experience. It models the authenticated user's profile, favorite vendors, vendor comments, activity history, API envelopes, component properties, and independent loading states.

The module is part of the `@flamingo-stack/openframe-frontend-core` library. It is a type-only boundary: the file exports interfaces and does not perform requests, transform data, manage state, or render UI.

Source: [openframe-frontend-core/src/types/profile.ts](https://github.com/flamingo-stack/openframe-oss-lib/blob/main/openframe-frontend-core/src/types/profile.ts)

## Scope and Responsibilities

Types Profile provides four related groups of contracts:

- **Domain records:** `ProfileResponse`, `VendorInfo`, `FavoriteResponse`, `CommentResponse`, and `ActivityResponse`.
- **Aggregated view data:** `ProfileData`, which combines the profile and its related collections.
- **API envelopes:** `FavoritesApiResponse`, `CommentsApiResponse`, and `ActivitiesApiResponse`.
- **UI contracts:** props for profile, favorite, comment, and activity components, plus `ProfileLoadingState`.

The module also reuses `DepartmentRef` for the user's department. That type is a compact department reference containing the department's identity and display metadata.

## Architecture Overview

Types Profile sits between backend-facing response data and frontend presentation components. Consumers can use the domain and envelope interfaces at the data boundary, then pass the same records into the component prop interfaces.

```mermaid
flowchart LR
    Api["Profile APIs"] --> Envelopes["API Response Interfaces"]
    Envelopes --> Records["Profile Domain Records"]
    Records --> Aggregate["ProfileData"]
    Records --> Components["Profile Component Props"]
    Loading["ProfileLoadingState"] --> Components
    Department["DepartmentRef"] --> Profile["ProfileResponse"]
```

## Domain Model

### ProfileResponse

`ProfileResponse` represents the signed-in user's profile.

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `string` | User identifier. |
| `name` | `string` | Display name. |
| `email` | `string` | User email address. |
| `profilePicture` | `string \| null` | Profile-picture reference, when available. |
| `joinDate` | `string` | Account or community join date. |
| `authProvider` | object | Authentication provider and optional provider list. |
| `companyName` | `string \| null` | Associated company name. |
| `jobTitle` | `string \| null` | User's job title. |
| `isCommunityMember` | `boolean` | Whether the user is a community member. |
| `lastSignIn` | `string \| null` | Most recent sign-in value, when available. |
| `department` | `DepartmentRef \| null` | Department reference, when assigned. |
| `employeeId` | `string \| null` | Employee identifier, when available. |

`authProvider.type` is a closed union: `google`, `microsoft`, `slack`, `slack_oidc`, or `email`. The optional `providers` array allows a response to include additional provider identifiers without changing the primary provider field.

### VendorInfo

`VendorInfo` is the shared vendor projection embedded in favorites. It contains catalog identity, presentation, classification, open-source status, ratings, pricing, repository information, and GitHub popularity.

The nullable fields are intentional. A vendor may not have a logo, rating, pricing model, repository, GitHub star count, category, or subcategory. Numeric ratings are represented as numbers when present, and `null` when no rating is available.

### FavoriteResponse

`FavoriteResponse` records a saved vendor:

- `id` identifies the favorite record.
- `createdAt` records when it was created.
- `vendor` contains the complete `VendorInfo` projection.

### CommentResponse

`CommentResponse` models a user's vendor comment. It includes the comment's text and title, creation time, vendor summary, and deletion permission.

The `type` field is either `pro` or `con`. The `importance` field is one of `Critical`, `Important`, or `Nice-to-have`. Consumers should use these unions rather than accepting arbitrary display strings.

The embedded vendor object is intentionally smaller than `VendorInfo`: it contains only `id`, `title`, `slug`, `logo`, and `category`. `canDelete` controls whether the current user may expose a delete action for the comment.

### ActivityResponse

`ActivityResponse` represents a profile activity entry. Its `vendor` association is nullable because an activity may not concern a vendor. `metadata` is also nullable and uses `Record<string, unknown>` so callers can preserve activity-specific fields without weakening the base contract to `any`.

## Aggregated Profile Data

`ProfileData` is the complete profile view model:

```text
ProfileData
├── profile: ProfileResponse
├── favorites: FavoriteResponse[]
├── comments: CommentResponse[]
└── activities: ActivityResponse[]
```

It is useful when a page loads the profile and all related sections as one logical object. The individual API response interfaces support independently fetched or paginated sections.

## API Response Contracts

```mermaid
flowchart TD
    ProfileEndpoint["Profile Endpoint"] --> ProfileResponseNode["ProfileResponse"]
    FavoritesEndpoint["Favorites Endpoint"] --> FavoritesEnvelope["FavoritesApiResponse"]
    CommentsEndpoint["Comments Endpoint"] --> CommentsEnvelope["CommentsApiResponse"]
    ActivitiesEndpoint["Activities Endpoint"] --> ActivitiesEnvelope["ActivitiesApiResponse"]
    FavoritesEnvelope --> FavoriteRecords["FavoriteResponse[]"]
    CommentsEnvelope --> CommentRecords["CommentResponse[]"]
    ActivitiesEnvelope --> ActivityRecords["ActivityResponse[]"]
```

### FavoritesApiResponse

Contains:

- `favorites: FavoriteResponse[]`
- `total: number`

The envelope provides the current result set and the total count.

### CommentsApiResponse

Contains:

- `comments: CommentResponse[]`
- `total: number`
- `hasMore: boolean`

`hasMore` is the pagination signal for the comments section. It lets a caller decide whether to expose or invoke a load-more operation without inferring pagination from array length.

### ActivitiesApiResponse

Contains:

- `activities: ActivityResponse[]`
- `total: number`

Unlike comments, the activity envelope does not expose a `hasMore` field. Consumers should follow the activity API's own retrieval policy rather than assuming that comments and activities paginate identically.

## Component Contracts

### ProfileHeaderProps

The profile header receives a `ProfileResponse` and an `onEditProfile` callback. The callback has no arguments and no return value, leaving navigation or modal behavior to the consuming component.

### FavoriteProductsGridProps

The favorite-products grid receives the current favorites and a required `loading` flag. `onViewAll` is optional, so the grid can be used both as a complete list and as a preview with a view-all affordance.

### CommentCardProps

A comment card receives one `CommentResponse`, a vendor-navigation callback keyed by `vendorSlug`, and a deletion callback keyed by `commentId`. The card does not own mutation or routing logic; it reports user intent to its parent.

### CommentsSectionProps

The comments section receives comments, a required loading flag, and an optional `onLoadMore` callback. The optional callback supports both finite lists and paginated views.

### ActivityItemProps

An activity item receives one `ActivityResponse`. Rendering logic can inspect the nullable vendor and metadata fields to choose an appropriate presentation.

## Loading State Model

`ProfileLoadingState` separates loading concerns by data family:

| Field | Controls |
| --- | --- |
| `profile` | Profile record loading. |
| `favorites` | Favorite vendors loading. |
| `comments` | Comments loading, including a section refresh or fetch. |
| `activities` | Activity history loading. |

This shape supports progressive rendering. A page can display the profile header while favorites, comments, and activities load independently.

```mermaid
stateDiagram-v2
    [*] --> Loading
    Loading --> ProfileReady: profile complete
    Loading --> FavoritesReady: favorites complete
    Loading --> CommentsReady: comments complete
    Loading --> ActivitiesReady: activities complete
    ProfileReady --> Viewable
    FavoritesReady --> Viewable
    CommentsReady --> Viewable
    ActivitiesReady --> Viewable
    Viewable --> Loading: section refresh
```

The states in the diagram describe independent section transitions rather than a runtime state machine exported by the module. `ProfileLoadingState` itself remains a simple four-boolean contract.

## Data Flow

A typical profile screen can use the contracts in the following order:

1. Request profile, favorites, comments, and activities through the application data layer.
2. Decode each result into its corresponding response interface.
3. Track request progress with the four fields of `ProfileLoadingState`.
4. Pass `ProfileResponse` to the profile header.
5. Pass favorite records to the favorite-products grid.
6. Pass comment records to the comments section and individual comment cards.
7. Pass each activity record to an activity item.
8. Invoke parent-owned callbacks for profile editing, vendor navigation, deletion, and loading more comments.

```mermaid
sequenceDiagram
    participant Page as Profile Page
    participant Data as Data Layer
    participant Services as Profile Services
    participant UI as Profile Components

    Page->>Data: Request profile sections
    Data->>Services: Fetch profile, favorites, comments, activities
    Services-->>Data: Return typed response envelopes
    Data-->>Page: Update records and loading flags
    Page->>UI: Provide typed component props
    UI-->>Page: Report edit, navigation, delete, or load-more intent
```

## Type-Safety and Integration Guidance

- Preserve the literal unions for authentication providers, comment type, and comment importance. Do not widen them to `string` at the UI boundary.
- Treat nullable fields as real response states. Render fallbacks for missing profile pictures, vendor logos, ratings, repositories, categories, and activity vendors.
- Keep `metadata` unknown-valued. Narrow individual properties after checking the activity type instead of casting the whole object.
- Use `hasMore` from `CommentsApiResponse` to control pagination. Do not infer it from `comments.length`.
- Keep callbacks in parent components when an action changes application state or navigation. The prop types intentionally expose intent rather than implementation.
- Keep loading flags independent so one slow section does not block the rest of the profile view.
- Use the compact vendor projection on `CommentResponse` where the UI needs only comment-card data; use `VendorInfo` where the full favorite/vendor detail is available.

## Boundaries and Non-Responsibilities

Types Profile does not define:

- HTTP routes or request functions.
- Date parsing or formatting rules.
- Authentication, authorization, or delete enforcement.
- Pagination mechanics beyond the `hasMore` response signal and optional callback.
- Vendor detail fetching.
- React components, hooks, stores, or side effects.

Those behaviors belong to the consumers of these contracts. The module's stable responsibility is to keep profile-related data and UI boundaries consistent across the frontend library.

## Published Library Context

The types are distributed as part of the `@flamingo-stack/openframe-frontend-core` package, published by the OpenFrame OSS Library. The package is consumed by OpenFrame frontend applications, which use these interfaces to coordinate profile data and presentation without duplicating response shapes.
