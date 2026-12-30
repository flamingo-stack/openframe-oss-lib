'use client';

/**
 * Endpoints runtime — sibling of ChatRuntime. Carries the API path
 * literals consumed by oss-lib components/hooks/utils so a host
 * application can override them (e.g. when running behind a reverse
 * proxy as `user1.openframe.ai` → `/api/mingo-guide/*`).
 *
 * The hub mounts `<HubRuntimeProvider>` at root with the
 * canonical hub paths; an embedded app mounts its own provider with
 * remapped paths. The pattern mirrors ChatRuntimeContext exactly:
 *
 *   - `useEndpointsRuntime()` returns null when no provider is mounted.
 *     For optional consumers that should gracefully no-op without one.
 *   - `useRequiredEndpointsRuntime()` throws on missing provider — for
 *     hooks/components that cannot function without endpoints.
 *
 * IMPORTANT for embedders: memoize the value passed to
 * `<EndpointsRuntimeContext.Provider value={...}>` (e.g. React.useMemo).
 * Reference changes invalidate downstream effect dependency arrays and
 * trigger unnecessary re-fetches.
 */

import { createContext, useContext } from 'react';

export interface EndpointsRuntime {
  /** GET active announcement (used by `<AnnouncementBar>` mount fetch + refocus revalidation). */
  announcementsUrl: string;
  accessCode: {
    /** POST validate access code. */
    validateUrl: string;
    /** POST consume / redeem access code after registration. */
    consumeUrl: string;
  };
  /** POST contact-form submission. */
  contactUrl: string;
  /** Base of the host's form-rescue draft endpoints: `POST <base>` saves a
   *  half-filled public form (upsert by `attempt_id`), `GET <base>/resume/<token>` reads one
   *  back for a resume link (`useFormRescue`). OPTIONAL: a host without them
   *  omits it and forms keep only this device's local draft. */
  formDraftsUrl?: string;
  /** GET base of the host's private-storage view proxy
   *  (`<base>/<bucket>/<object>`). `ClaudeEmbed` derives artifact mirror
   *  urls under it (`<base>/design-briefs/<uuid>.html`). OPTIONAL: a host
   *  without the proxy simply omits it and claude embeds fall back to
   *  claude.ai — no probing happens. */
  storageViewBaseUrl?: string;
  /** GET the host's FAQ list (the hub's `/api/faqs`). Every `FaqSection` reads its questions from it, and a shared
   *  page of the lib (roadmap, delivery, releases, onboarding guides, downloads, legal documents) draws its own FAQ
   *  block from it, for the page's topic (`usePageTopic`). OPTIONAL: a host whose layout draws every page's FAQ itself
   *  (the hub) leaves it unset, and `FaqSection` then asks the same-origin `/api/faqs`. */
  faqsUrl?: string;
  /** GET the host's related content (the hub's `/api/related-content`). With `faqsUrl`, a record page of the lib (a
   *  guide, a release, a security story) draws its related content and FAQ from the two. OPTIONAL: a host that fills
   *  the page's slot itself (the hub) leaves it unset, and `RelatedContentSection` then asks the same-origin path. */
  relatedContentUrl?: string;
  /** GET base of the host's icon images (the hub's `/api/icons`): `<base>/<name>?theme=light|dark` answers library icon
   *  `name` as a PNG. Where an icon leaves React (an MCP result, an email) its images are `entityIconImages(icon, <base>)`
   *  (`utils/named-icon`); in React, `EntityIcon` draws the same value. OPTIONAL: nothing in the lib fetches it. */
  iconsUrl?: string;
  /** GET base of the host's YouTube poster resolver (`<base>/<videoId>` answers the sharpest poster that video
   *  really has, as a redirect). The player draws it instead of `youtubePosterUrl` (`hqdefault`, 480px), because
   *  only a server can tell which sizes exist: YouTube answers a missing size with a 404 that still carries a
   *  120x90 placeholder image, so a browser's `onError` never fires. OPTIONAL: without it the player draws
   *  `hqdefault`, which every public video has. */
  youtubePosterBaseUrl?: string;
}

export const EndpointsRuntimeContext = createContext<EndpointsRuntime | null>(null);

/**
 * Optional read — returns null when no provider is mounted. Use for
 * surfaces that should silently skip the fetch (e.g. announcement
 * polling on a page rendered outside the provider tree).
 */
export function useEndpointsRuntime(): EndpointsRuntime | null {
  return useContext(EndpointsRuntimeContext);
}

/**
 * Strict variant — throws on missing provider. Use for consumers that
 * cannot function without an endpoint (form submission, code
 * validation). In tests/Storybook, wrap with the hub's
 * `<HubRuntimeProvider>` or a stub
 * `<EndpointsRuntimeContext.Provider value={mockedEndpoints}>`.
 */
export function useRequiredEndpointsRuntime(): EndpointsRuntime {
  const v = useContext(EndpointsRuntimeContext);
  if (!v) {
    throw new Error(
      '[endpoints-runtime] hook called outside an <EndpointsRuntimeContext.Provider>. ' +
        'Hub: mount <HubRuntimeProvider> in your providers tree. ' +
        'Embedded app: mount your own provider with proxied URLs at the tree root. ' +
        'Tests/Storybook: wrap render() in <EndpointsRuntimeContext.Provider value={mocked}>.',
    );
  }
  return v;
}
