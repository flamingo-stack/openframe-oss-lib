# Social Links Manager

The Social Links Manager is a controlled React component for editing a person's collection of social or website links. It renders one editable row per link, allows the host application to select the available networks, supports optional public or internal visibility, displays host-provided validation messages, and emits the complete updated collection through `onChange`.

The component is part of the Frontend Core library under `src/components/features/social-links-manager.tsx`. It does not persist data or perform URL validation itself. The consuming form owns the link state, validation rules, persistence, and server-side enforcement.

## Purpose and Responsibilities

The Social Links Manager provides the presentation and interaction layer for social-link collections:

- Renders the current `links` array as editable rows.
- Lets a user select a network from the supplied `platforms` list.
- Lets a user edit each link address.
- Optionally lets a user choose between public and internal visibility.
- Removes individual links.
- Adds a new link using the first supplied platform, or `website` when no platform is supplied.
- Shows a loading state while platform data or related form data is being read.
- Displays a caller-provided error below the affected address field.
- Resolves a suitable social-network icon from platform metadata, with a website-oriented fallback lookup.

It intentionally leaves the following concerns to its caller:

- State storage and persistence.
- URL or username validation.
- Duplicate-link policy.
- Platform availability and ordering.
- Authorization and server-side visibility enforcement.
- Whether the optional `username` field is collected or serialized.

## Module Location

The implementation is located at:

`openframe-frontend-core/src/components/features/social-links-manager.tsx`

The module imports shared utilities and UI primitives from Frontend Core. The component is exported as `SocialLinksManager`; its public data contracts are `SocialLink` and `SocialPlatform`.

## Architecture Overview

The component follows a controlled-component architecture. The parent supplies the current model and receives a replacement model after every edit. The manager does not mutate the input array in place.

```mermaid
flowchart TD
    ParentForm["Parent Form"] -->|"links and platforms"| Manager["Social Links Manager"]
    ParentForm -->|"errorOf and loading"| Manager
    Manager -->|"onChange(updated links)"| ParentForm
    Manager --> UI["Shared UI Primitives"]
    Manager --> Icons["Social Icon Resolution"]
    Icons --> PlatformUtils["normalizeSocialPlatform"]
    UI --> Loading["LoadingWhen"]
    UI --> Controls["Select, Input, and Button"]
```

## Public Data Contracts

### Social Link

`SocialLink` describes one editable entry:

| Property | Type | Required | Description |
| --- | --- | --- | --- |
| `platform` | `string` | Yes | The platform identifier. It is matched against `SocialPlatform.name`. |
| `url` | `string` | Yes | The profile, page, or website address being edited. |
| `username` | `string` | No | Optional caller-owned username metadata. The current manager does not render or update it. |
| `visibility` | `'external' \| 'internal'` | No | Controls whether the link is public or internal. Omitted values are displayed as `external`. |

The component preserves unknown properties on an existing link when updating `platform`, `url`, or `visibility`, because each update spreads the existing link before applying the changed fields.

### Social Platform

`SocialPlatform` describes a network that can be offered in the platform selector:

| Property | Type | Required | Description |
| --- | --- | --- | --- |
| `id` | `string` | Yes | Host-defined platform identifier. The component does not use this field for selection. |
| `name` | `string` | Yes | The value stored in `SocialLink.platform` and used as the selector value. |
| `display_name` | `string` | Yes | Human-readable label shown in the selector and used in accessibility labels. |
| `icon_name` | `string` | Yes | Preferred icon lookup name. |
| `url_pattern` | `string` | No | Host-defined URL pattern metadata. It is not enforced by this component. |
| `placeholder` | `string` | No | Address-field placeholder for this platform. |
| `enabled` | `boolean` | Yes | Host-defined availability metadata. Filtering is expected before the list reaches this component. |

The supplied array order is preserved in the selector. The first platform is also the default platform for a newly added link.

## Component Inputs

The implementation accepts the following props through its internal `SocialLinksManagerProps` interface:

| Prop | Type | Default | Description |
| --- | --- | --- | --- |
| `links` | `SocialLink[]` | None | Current controlled collection. |
| `onChange` | `(links: SocialLink[]) => void` | None | Called with the complete next collection after an add, edit, or removal. |
| `platforms` | `SocialPlatform[]` | `[]` | Networks offered in the selector and used for labels, placeholders, and icons. |
| `showVisibility` | `boolean` | `true` | Shows or hides the visibility selector for every row. |
| `errorOf` | `(link: SocialLink) => string \| undefined` | None | Returns the validation message for a link, if any. |
| `loading` | `boolean` | `false` | Passes loading state to `LoadingWhen`. |
| `className` | `string` | None | Additional class names applied to the outer layout container. |

There is no direct `username` input, submit callback, persistence callback, or built-in validation callback.

## Rendering Model

Each entry is rendered as a flexible row containing:

1. A network selector.
2. An address input.
3. An optional visibility selector.
4. A remove button.

The row uses a wrapping flex layout. The network selector has a flexible minimum width of 200 pixels, while the address and visibility controls share the remaining horizontal space. The visibility area uses a fixed width of 120 pixels. The address area receives additional bottom room when an error is present so the message does not collide with adjacent controls.

On narrow layouts, the row can wrap and the network selector can sit above the address controls. This makes the component suitable for form columns and other constrained surfaces.

```mermaid
flowchart LR
    Row["Social Link Row"] --> Network["Network Selector"]
    Row --> Address["Profile URL Input"]
    Row --> Visibility["Visibility Selector"]
    Row --> Remove["Remove Button"]
    Network --> PlatformList["Supplied Platform List"]
    Address --> ErrorMessage["Optional Caller Error"]
```

## State And Update Flow

The manager is controlled: `links` is always read from props, and every interaction creates a new array for `onChange`.

### Editing A Link

When a platform, address, or visibility value changes, `updateLink` maps over the current array and shallow-merges the changed fields into the matching index. All other entries remain unchanged.

```mermaid
sequenceDiagram
    participant User
    participant Manager as Social Links Manager
    participant Parent as Parent Form
    User->>Manager: Change platform, address, or visibility
    Manager->>Manager: Map links and merge the changed fields
    Manager-->>Parent: onChange(updated links)
    Parent->>Manager: Render with the new links prop
```

### Adding A Link

The add button appends a new entry with an empty address. Its platform is the first item in `platforms`; if the list is empty, the fallback platform is `website`.

```mermaid
flowchart TD
    Add["User Selects Add Social Link"] --> HasPlatform{{"Is a platform supplied?"}}
    HasPlatform -->|"Yes"| First["Use platforms[0].name"]
    HasPlatform -->|"No"| Website["Use website"]
    First --> Append["Append an empty SocialLink"]
    Website --> Append
    Append --> Notify["Call onChange with the new array"]
```

### Removing A Link

The remove button filters out the row at the current index and emits the resulting array. The button label includes the resolved display name, for example `Remove LinkedIn` when the platform metadata is available.

## Visibility Behavior

Visibility controls are shown by default. The selector maps the stored values as follows:

| Stored value | Display label | Intended meaning |
| --- | --- | --- |
| `external` | `Public` | The link is visible outside the internal audience. |
| `internal` | `Internal` | The link is intended for internal visibility. |

If a link has no `visibility`, the selector displays `external`. Changing the selector writes the selected value onto that link.

The component's documentation comment states that internal links render only on company-hub and are server-enforced. The manager itself does not enforce that policy; consumers and the server must apply it when displaying or storing links.

When `showVisibility` is `false`, the selector is omitted and the address region receives a wider flex basis. This is appropriate where every link is already public or visibility is managed elsewhere.

## Platform And Icon Resolution

The platform selector uses `platform.name` as its value and displays `platform.display_name`. The address placeholder uses `platform.placeholder` when provided, otherwise it falls back to `Profile URL`.

For each platform option, `networkIcon` attempts icon lookup in this order:

1. `platform.icon_name`.
2. `platform.name`.
3. `website`.

Each candidate is normalized with `normalizeSocialPlatform` before being passed to `socialIcon`. The first resolved icon is rendered at a fixed size with secondary text styling. If no icon is found, the option is rendered without an icon rather than failing.

```mermaid
flowchart TD
    Platform["Social Platform"] --> CandidateNames["icon_name, name, website"]
    CandidateNames --> Normalize["normalizeSocialPlatform"]
    Normalize --> Lookup["socialIcon"]
    Lookup --> Found{{"Icon found?"}}
    Found -->|"Yes"| RenderIcon["Render platform icon"]
    Found -->|"No"| RenderText["Render display name without icon"]
```

## Loading Behavior

The full manager layout is wrapped in `LoadingWhen`. When `loading` is true, the shared loading scope controls how the content is presented. The manager still receives the same controlled props and does not create a separate loading model.

Consumers should use `loading` while the platform list or initial link data is unavailable. Because the component defaults `platforms` to an empty array, an empty platform list is valid, but a newly added link will use `website` and existing links may display their stored platform identifier when no matching metadata exists.

## Validation And Error Display

Validation is deliberately injected through `errorOf`. For each rendered link, the component calls `errorOf(link)` and passes the result to the address `Input` as its `error` prop.

Important behavior:

- `undefined` means that no message is displayed.
- The error is calculated per link during rendering.
- The network selector and visibility selector are not given an error by this component.
- Pressing Enter in the address input is prevented and stopped from propagating, so editing a link does not accidentally submit a surrounding form.
- The component does not normalize, parse, or validate the URL.

A parent can therefore validate against the current form model and return messages such as an invalid URL or a duplicate platform without coupling those rules to the manager.

## Interaction And Accessibility Details

The implementation uses shared controls and explicit labels:

- The network selector has `aria-label="Network"`.
- The address input uses the resolved platform name in its label, such as `GitHub address`.
- The visibility selector has `aria-label="Social link visibility"`.
- Each remove button includes the resolved platform name in its accessible label.
- The add and remove actions are buttons with `type="button"`, avoiding implicit form submission.
- Enter in the address input is handled as an editing keystroke rather than a submit action.

The component relies on the shared `Select`, `Input`, `Button`, icon, and loading primitives for the remaining keyboard, focus, visual, and error-state behavior.

## Data Flow And Ownership

The following ownership boundaries are important when integrating the component:

| Concern | Owner |
| --- | --- |
| Current link array | Parent form or state container |
| Platform catalog and ordering | Host application |
| Platform filtering by `enabled` | Host application |
| URL-pattern validation | Parent form or validation layer |
| Error message generation | `errorOf` callback supplied by the parent |
| Persistence | Parent form or API layer |
| Internal-link authorization | Server and consuming product surface |
| Icon fallback and row rendering | Social Links Manager |

```mermaid
flowchart TD
    Catalog["Host Platform Catalog"] --> Filter["Host Filtering and Ordering"]
    Filter --> Manager["Social Links Manager"]
    Stored["Stored Social Links"] --> Parent["Parent Form State"]
    Parent --> Manager
    Manager -->|"Edited collection"| Parent
    Parent --> Validate["Host Validation"]
    Validate -->|"errorOf"| Manager
    Parent --> Persist["Persistence Layer"]
    Persist --> Stored
    Persist --> ServerPolicy["Server Visibility Enforcement"]
```

## Integration Guidance

A typical integration should:

1. Load or initialize the `SocialLink[]` value in the parent.
2. Load the host's ordered `SocialPlatform[]` catalog.
3. Pass both values to `SocialLinksManager`.
4. Update parent state from `onChange`.
5. Supply `errorOf` when validation feedback is needed.
6. Set `loading` until the initial data needed by the form is available.
7. Persist the final collection outside the component.

Example usage:

```tsx
const [links, setLinks] = useState<SocialLink[]>(initialLinks);

<SocialLinksManager
  links={links}
  onChange={setLinks}
  platforms={platforms}
  showVisibility={canChooseVisibility}
  errorOf={validateSocialLink}
  loading={platformsLoading}
/>
```

The parent should treat `onChange` as replacing the collection, not as a patch event. If persistence is asynchronous, the parent can debounce or submit the updated array according to its form lifecycle.

## Edge Cases

### Empty Platform Catalog

With no platforms, the selector has no options and a new link defaults to `website`. Existing links remain editable by address, and their display name falls back to the raw stored platform value.

### Unknown Stored Platform

If a stored link's platform is absent from the supplied catalog, the selector receives the unknown value while the visible name falls back to that value. The parent should reconcile stale platform values if the host catalog changes.

### Missing Platform Icon

The manager tries the configured icon name, platform name, and `website`. If all lookups fail, it safely omits the icon.

### Missing Visibility

The UI treats an omitted visibility value as `external`, but the current link object is not automatically rewritten until the user changes the selector. Consumers that require explicit serialization should normalize the collection before persistence.

### Existing Username Data

`username` is part of the public `SocialLink` shape but has no visible control in this implementation. Updates preserve it because the existing link is spread into the new object.

### Multiple Links

The component allows any number of entries and does not enforce unique platforms. If only one link per network is valid, the parent must enforce that rule through validation or by controlling the available actions.

## Performance And Identity Considerations

The component creates a new array for every edit, add, and removal, which is appropriate for controlled React state and change detection. Each row currently uses its array index as its React key. This means that removing a row can cause later rows to be reconciled by position. Because the fields are controlled by their values, the displayed data remains correct, but callers should avoid relying on row-local uncontrolled state around this component.

The `updateLink` callback is recreated during render and performs a linear map over the collection. This is straightforward for the expected form-sized lists. The component does not memoize platform lookup, icon lookup, or row rendering.

## Testing Considerations

Tests for the Social Links Manager should cover:

- Rendering one row for each supplied link.
- Selecting a different platform and preserving the other link fields.
- Editing an address and emitting the updated collection.
- Preserving `username` and other existing link fields during updates.
- Adding with the first platform in the supplied list.
- Adding with the `website` fallback when the platform list is empty.
- Removing only the selected row.
- Showing and hiding the visibility selector.
- Defaulting an omitted visibility value to `Public`.
- Rendering caller-provided address errors.
- Preventing Enter from submitting the surrounding form.
- Showing the loading state.
- Rendering icons when a candidate resolves and omitting them safely when none resolves.
- Handling an unknown stored platform without throwing.

## Summary

The Social Links Manager is a reusable, presentation-focused editor for social-link collections. Its central design is controlled state: the parent owns the model and business rules, while the manager supplies consistent rows, selectors, inputs, icon resolution, loading presentation, and add/remove interactions. This separation keeps platform policy, URL validation, persistence, and visibility authorization outside the UI component while making the editor adaptable to member profiles, company hubs, and other product surfaces.