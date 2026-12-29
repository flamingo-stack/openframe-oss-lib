'use client';

import { createElement, type ReactNode, useEffect, useState } from 'react';
import { UnifiedSkeleton } from '../loading/unified-skeleton';
import { useLoadingScope, LoadingWhen } from '../ui/loading-scope';
import {
  PRODUCT_SCREEN_NARROW_UNDER,
  PRODUCT_SCREEN_READABLE_WIDTH,
  ProductScreenFrame,
  type ProductScreenFrameProps,
  type ProductScreenLayout,
} from '../ui/product-screen-frame';
import { useProductDemoCasts } from './cast';
import { PRODUCT_SCREEN_LOADERS } from './registry';
import { PRODUCT_SCREEN_LABELS, type ProductScreenKey } from './screen-keys';
import { PRODUCT_SCREEN_LOADING } from './screen-loading';
import type { ProductScreenComponent } from './types';

/** The screens whose code has arrived, kept for the page's life: a screen shown again renders at once. */
const LOADED_SCREENS = new Map<ProductScreenKey, ProductScreenComponent>();

/**
 * Fetches a screen's code outside a loading scope (a page's loading state fetches nothing) and re-renders once it is
 * here. No Suspense: the frame keeps the SAME loading view mounted until the code arrives, so the loading state is
 * drawn once and never torn down and mounted again (that was the double loading).
 */
function useScreenCode(screen: ProductScreenKey, fetch: boolean): void {
  const [, setArrived] = useState(0);
  useEffect(() => {
    if (!fetch || LOADED_SCREENS.has(screen)) return undefined;
    let live = true;
    void PRODUCT_SCREEN_LOADERS[screen]().then(module => {
      LOADED_SCREENS.set(screen, module.default);
      if (live) setArrived(count => count + 1);
    });
    return () => {
      live = false;
    };
  }, [screen, fetch]);
}

/** Frame heights of the two renderings: constants, so the loading state and the loaded screen are one box. */
export const PRODUCT_SCREEN_HEIGHT = 440;
export const PRODUCT_SCREEN_COMPACT_HEIGHT = 300;

/**
 * The narrowest layout a screen reads well at, where that is wider than a
 * host's readable width: the device list's customer column breaks a name
 * mid-word below it; the logs grid beside its open drawer needs 880px for the
 * time, the status and the message (the drawer and the padding take 464px); the
 * software form is laid out wide so the package, the schedule and the picked
 * devices all fit the frame's height; the scripts screen puts a schedule's name,
 * its timing and its repeat on one row. A frame never lays such a screen out
 * narrower.
 */
const MIN_LAYOUT_WIDTH: Partial<Record<ProductScreenKey, number>> = {
  devices: 1120,
  logs: 1360,
  'software-update': 1400,
  scripts: 1400,
};

/**
 * A compact screen that has no layout of its own for a phone's card: the
 * remote desktop's control bar needs more room than such a card gives, or the
 * device's name is gone, so there it is laid out at this width and scaled.
 */
const PHONE_LAYOUT_WIDTH: Partial<Record<ProductScreenKey, number>> = {
  'remote-session': 380,
};

export interface ProductScreenProps extends Omit<ProductScreenFrameProps, 'layouts' | 'label' | 'height'> {
  screen: ProductScreenKey;
  /** Only the narrow rendering, in the short frame. Without it a frame too narrow for the full screen shows it anyway. */
  compact?: boolean;
  /** Overrides the registry's label. */
  label?: string;
  /** Overrides the frame height of the rendering. */
  height?: number | string;
}

/** The renderings of a screen its frame chooses from: the full screen while it is readable, then the narrow one. */
function layoutsOf(
  screen: ProductScreenKey,
  onlyCompact: boolean,
  render: (compact: boolean) => ReactNode,
): ProductScreenLayout[] {
  const narrow = { children: render(true), width: PRODUCT_SCREEN_READABLE_WIDTH };
  if (onlyCompact) {
    // A card is short, so a wide one (a tablet's) shows the screen scaled, not the top of an unscaled one.
    const card = { ...narrow, from: PRODUCT_SCREEN_NARROW_UNDER };
    const phoneWidth = PHONE_LAYOUT_WIDTH[screen];
    return phoneWidth === undefined ? [card] : [card, { ...narrow, width: phoneWidth, from: 0 }];
  }
  return [{ children: render(false), width: MIN_LAYOUT_WIDTH[screen] ?? PRODUCT_SCREEN_READABLE_WIDTH }, narrow];
}

/** What a screen draws while its code loads: its own view in its loading state (`PRODUCT_SCREEN_LOADING`), else the
 *  frame's box. */
function ScreenLoading({ screen, compact }: { screen: ProductScreenKey; compact: boolean }) {
  const Loading = PRODUCT_SCREEN_LOADING[screen];
  // Always in a loading scope: before the frame is measured (its scope) and while the screen's code downloads (the
  // Suspense fallback) the view is drawn the SAME way, so the first paint and the fallback are one loading state.
  return (
    <LoadingWhen loading>
      {Loading ? <Loading compact={compact} /> : <UnifiedSkeleton className="h-full w-full" />}
    </LoadingWhen>
  );
}

/**
 * One product screen of the registry, in its frame. The screen's code is
 * downloaded when this mounts; until then the frame draws the screen in its
 * loading state, and until the host has drawn who plays it
 * (`ProductDemoCastProvider`). In a page's loading scope it stays in that state
 * and fetches nothing.
 */
export function ProductScreen({ screen, compact = false, label, height, ...frame }: ProductScreenProps) {
  const inLoadingScope = useLoadingScope();
  const loading = useProductDemoCasts() === null || inLoadingScope;
  useScreenCode(screen, !inLoadingScope);
  const Screen = LOADED_SCREENS.get(screen);
  return (
    <ProductScreenFrame
      {...frame}
      label={label ?? PRODUCT_SCREEN_LABELS[screen]}
      height={height ?? (compact ? PRODUCT_SCREEN_COMPACT_HEIGHT : PRODUCT_SCREEN_HEIGHT)}
      layouts={layoutsOf(screen, compact, narrow =>
        // The arrived screen is a module's component, kept in `LOADED_SCREENS`: never created during render.
        loading || !Screen ? (
          <ScreenLoading screen={screen} compact={narrow} />
        ) : (
          createElement(Screen, { compact: narrow })
        ),
      )}
    />
  );
}
