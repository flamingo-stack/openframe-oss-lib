/**
 * Layout steps in px, the one place they are written. `viewport` is the window
 * step (`md:`, `useMdUp`), `content` its content-area counterpart
 * (`content-md:`, `useContentMdUp`): the viewport step less the navigation.
 *
 * Imported by tailwind.config.ts, so it must stay free of imports and aliases.
 */
export const LAYOUT_STEPS = {
  sm: { viewport: 640, content: 640 },
  md: { viewport: 800, content: 720 },
  lg: { viewport: 1280, content: 1024 },
  xl: { viewport: 1440, content: 1216 },
  '2xl': { viewport: 1536, content: 1312 },
} as const;

/**
 * Where a list reorders by dragging: a mouse or a trackpad, from the tablet step up. The one place it is written, read
 * by `useDragAndDropEnabled` and by the `can-drag:` / `no-drag:` variants. Why each part: `useDragAndDropEnabled`.
 */
export const DRAG_AND_DROP_MEDIA = `(pointer: fine) and (hover: hover) and (min-width: ${LAYOUT_STEPS.md.viewport}px)`;
