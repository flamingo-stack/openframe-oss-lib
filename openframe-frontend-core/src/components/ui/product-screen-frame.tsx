'use client';

import { type CSSProperties, type ReactNode, useLayoutEffect, useRef, useState } from 'react';
import { LAYOUT_STEPS } from '../../styles/layout-steps';
import { cn } from '../../utils/cn';
import { PagePicture } from '../layout/page-picture';
import { LoadingWhen } from './loading-scope';
import { CollisionBoundaryContext, PortalContainerContext } from './portal-container';

/** The width a product screen is laid out at: the product's desktop layout at its smallest, so its scaled text is as large as it can be. */
export const PRODUCT_SCREEN_READABLE_WIDTH = LAYOUT_STEPS.lg.content;

/** Under this width a screen fits its frame unscaled, in the product's own narrow layout; from it, a table would be cut. */
export const PRODUCT_SCREEN_NARROW_UNDER = LAYOUT_STEPS.md.content;

/** The size under which a screen's body text (`text-h4`) is never drawn. */
const READABLE_TEXT_PX = 10;
const BODY_TEXT_VAR = '--font-size-h4-body';
const BODY_TEXT_PX = 18;

/** The frame's CSS variable that carries the screen's scale. */
const SCALE_VAR = '--product-screen-scale';

/** One rendering of a screen: laid out at `width` and scaled down to a narrower frame. */
export interface ProductScreenLayout {
  /** The product screen: the product's own component with fixture data. */
  children: ReactNode;
  width: number;
  /** The frame width from which this rendering is used. Default: from where its body text is still readable. */
  from?: number;
}

export interface ProductScreenFrameProps {
  /**
   * The screen's renderings, the fullest first. The frame shows the first one it is wide enough for; a frame too narrow
   * for all of them shows the last one unscaled, in the product's own narrow layout.
   */
  layouts: readonly ProductScreenLayout[];
  /** What the picture shows, for assistive tech (the content itself is hidden from it). */
  label: string;
  /** Height of the frame; the screen is cropped to it. A number is px. */
  height: number | string;
  /** Whose accent the screen carries. Default `openframe`. */
  appType?: string;
  /** Fade the cropped bottom edge into the surface behind the frame. Default true. */
  fade?: boolean;
  className?: string;
}

/** The body text's size where the frame stands: a phone's window has a smaller one, so there a screen may shrink less. */
function bodyTextPx(element: HTMLElement): number {
  const size = getComputedStyle(element).getPropertyValue(BODY_TEXT_VAR).trim();
  const value = Number.parseFloat(size);
  if (!value) return BODY_TEXT_PX;
  return size.endsWith('rem') ? value * Number.parseFloat(getComputedStyle(document.documentElement).fontSize) : value;
}

/**
 * The frame width from which each layout is used, in px and as the CSS that says the same before the frame is measured.
 * The last one also takes every frame its narrow layout would be cut in, whatever its text's size.
 */
type LayoutStep = Pick<ProductScreenLayout, 'width' | 'from'>;
function layoutFrom({ width, from }: LayoutStep, last: boolean, bodyPx: number): number {
  const readable = from ?? (width * READABLE_TEXT_PX) / bodyPx;
  return last ? Math.min(readable, PRODUCT_SCREEN_NARROW_UNDER) : readable;
}
function layoutFromCss({ width, from }: LayoutStep, last: boolean): string {
  const readable =
    from !== undefined ? `${from}px` : `calc(${width}px * (${READABLE_TEXT_PX}px / var(${BODY_TEXT_VAR})))`;
  return last ? `min(${readable}, ${PRODUCT_SCREEN_NARROW_UNDER}px)` : readable;
}

/** Which layout a measured frame shows, and whether it is scaled to it. */
interface Fit {
  layout: number;
  scaled: boolean;
}

/** One rendering in the frame. Its overlays portal into it, so they are scaled with it. */
function ScreenLayer({ style, pending, children }: { style: CSSProperties; pending: boolean; children: ReactNode }) {
  const [portalHost, setPortalHost] = useState<HTMLDivElement | null>(null);
  return (
    <PortalContainerContext.Provider value={portalHost}>
      <div inert aria-hidden className={cn('ods-content-area', pending && 'product-screen-pending')} style={style}>
        <div className="ods-content-scope">
          {/* Until measured (the server's HTML, a page without scripts) the screen is its own loading state: every
              component in it draws its skeleton, so the window shows the screen's shape instead of nothing, and
              the unscaled real screen is never painted. */}
          {/* One tree whether measured or not: only the scope turns off, so nothing inside is mounted twice. */}
          <LoadingWhen loading={pending}>
            <PagePicture>{children}</PagePicture>
          </LoadingWhen>
        </div>
        <div ref={setPortalHost} style={{ display: 'contents' }} />
      </div>
    </PortalContainerContext.Provider>
  );
}

/**
 * A product screen shown as a picture on a marketing page.
 *
 * Each layout is the real product component. The frame is a content area, so every `content-*` layout switch inside
 * reads the FRAME's width, never the window's. A layout is laid out at its own `width` and scaled down to the frame (a
 * transform does not change the width a container query reads, so it keeps its desktop layout).
 *
 * The frame decides which layout it shows, so no page has a breakpoint of its own: a layout is used only while its body
 * text is drawn at 10px or more (`READABLE_TEXT_PX`), then the next, simpler one, then that one unscaled.
 *
 * It is a picture: the content is `inert` and hidden from assistive tech, and the frame is `role="img"` with `label`.
 * Overlays the content opens (a menu a fixture shows open) portal into the frame and collide with its edges, and the
 * frame's `data-app-type` gives them the product's accent too.
 */
export function ProductScreenFrame({
  layouts,
  label,
  height,
  appType = 'openframe',
  fade = true,
  className,
}: ProductScreenFrameProps) {
  const frameRef = useRef<HTMLDivElement>(null);
  const [frame, setFrame] = useState<HTMLDivElement | null>(null);
  // Null until measured: the frame keeps its box and the screen draws as its own loading state, so the first paint is
  // never the unscaled real screen. React holds only which layout fits (it changes at a few widths); the scale changes
  // with every pixel of a resize, so it is written to a CSS variable on the frame and never re-renders the screen.
  const [fit, setFit] = useState<Fit | null>(null);
  // The layouts' sizes, not their elements (new on every render), decide the fit.
  const steps = JSON.stringify(layouts.map(({ width, from }) => ({ width, from })));

  useLayoutEffect(() => {
    const element = frameRef.current;
    if (!element) return undefined;
    setFrame(element);
    const all = JSON.parse(steps) as LayoutStep[];
    const measure = () => {
      const available = element.clientWidth;
      const bodyPx = bodyTextPx(element);
      const found = all.findIndex((layout, at) => available >= layoutFrom(layout, at === all.length - 1, bodyPx));
      const layout = found < 0 ? all.length - 1 : found;
      const scaled = found >= 0 && available < all[layout].width;
      element.style.setProperty(SCALE_VAR, String(scaled ? available / all[layout].width : 1));
      setFit(before => (before?.layout === layout && before.scaled === scaled ? before : { layout, scaled }));
    };
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(element);
    return () => observer.disconnect();
  }, [steps]);

  const styleOf = (at: number): CSSProperties => {
    const layout = layouts[at];
    // Before the frame is measured (the server's HTML, until hydration) the stylesheet picks the layout and lays it out
    // the way the measure will (`styles/product-screen-frame.css`), so the loading form a first paint shows is the
    // loaded screen's own layout.
    if (!fit) {
      const last = at === layouts.length - 1;
      return {
        '--product-screen-design-width': `${layout.width}px`,
        '--product-screen-scale-from': layoutFromCss(layout, last),
        '--product-screen-shown-from': last ? '0px' : layoutFromCss(layout, last),
        ...(at > 0 && { '--product-screen-shown-under': layoutFromCss(layouts[at - 1], false) }),
      } as CSSProperties;
    }
    if (fit.scaled) {
      return {
        width: layout.width,
        // The crop is in frame pixels, so the unscaled box is taller by the same factor.
        height: `calc(100% / var(${SCALE_VAR}))`,
        transform: `scale(var(${SCALE_VAR}))`,
        transformOrigin: 'top left',
      };
    }
    // Unscaled, the screen still needs to be the containing block of anything the product pins with `position: fixed`
    // (a form's action bar), or it escapes to the window.
    return { width: '100%', height: '100%', transform: 'translateZ(0)' };
  };

  return (
    <div
      ref={frameRef}
      role="img"
      aria-label={label}
      data-app-type={appType}
      className={cn('product-screen-frame relative overflow-hidden', className)}
      style={{ height }}
    >
      <CollisionBoundaryContext.Provider value={frame}>
        {layouts.map((layout, at) =>
          fit && fit.layout !== at ? null : (
            <ScreenLayer key={`${layout.width}:${layout.from ?? ''}:${at}`} style={styleOf(at)} pending={!fit}>
              {layout.children}
            </ScreenLayer>
          ),
        )}
      </CollisionBoundaryContext.Provider>
      {fade && (
        <div
          aria-hidden
          className="pointer-events-none absolute inset-x-0 bottom-0 h-16 bg-gradient-to-t from-ods-bg to-transparent"
        />
      )}
    </div>
  );
}
