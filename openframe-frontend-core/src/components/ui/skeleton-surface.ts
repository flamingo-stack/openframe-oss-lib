/**
 * THE two pulses of the library, and the only places `animate-pulse` is written (a test fails on any other).
 * A plain module, with no client directive, so a server component can read the strings itself.
 *
 * - `SKELETON_SURFACE_CLASS`: what a skeleton looks like, the pulsing surface every loading shape draws
 *   (`UnifiedSkeleton` and its presets, `TextHold`'s bars). One class, `ods-skeleton`, which the preset's
 *   `odsSkeletonPlugin` (tailwind.config.ts) builds from `SKELETON_SURFACE_UTILITIES`: a loading page draws hundreds
 *   of surfaces, and five utilities on each were 50 KB of one blog post's HTML (CU-17tkuw6bu86). A surface stops the
 *   pulse of every surface inside it: a skeleton drawn inside another one pulses with its parent, once, never twice
 *   over (two opacity animations multiplied read as a faster, harsher pulse). Reduced motion stops it.
 * - `LIVE_PULSE_CLASS`: a live indicator that is not a loading state (a "working" status dot, a connecting
 *   light, a busy mark). Same animation and timing as the skeleton, so the page has one rhythm.
 */
export const SKELETON_SURFACE_MARKER = 'ods-skeleton';

export const SKELETON_SURFACE_CLASS = SKELETON_SURFACE_MARKER;

/** What `.ods-skeleton` is made of (`odsSkeletonPlugin`), beside the reduced-motion stop and the nested stop. */
export const SKELETON_SURFACE_UTILITIES = 'animate-pulse bg-ods-skeleton';

export const LIVE_PULSE_CLASS = 'animate-pulse motion-reduce:animate-none';
