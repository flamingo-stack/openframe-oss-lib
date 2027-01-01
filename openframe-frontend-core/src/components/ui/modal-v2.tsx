'use client';

import {
  type ReactNode,
  createContext,
  forwardRef,
  useContext,
  useRef,
  useEffect,
  useLayoutEffect,
  useState,
} from 'react';
import { createPortal } from 'react-dom';
import { RemoveScroll } from 'react-remove-scroll';
import { ViewportBreakpoints } from '../../hooks/ui/use-content-breakpoint';
import { cn } from '../../utils/cn';
import { focusReturnTarget } from '../../utils/focus-return-target';
import { XmarkIcon } from '../icons-v2-generated';
import { Button } from './button';
import { CollisionBoundaryContext, PortalContainerContext } from './portal-container';

// Duration of the open/close animation in ms — keep in sync with the
// `duration-200` utilities applied to the backdrop and panel below.
const ANIMATION_DURATION = 200;

const ModalContext = createContext<{ onClose?: () => void }>({});

/**
 * Panel width, as a named variant rather than a per-call-site `max-w-*`.
 * `medium` is the single-column form width; `wide` is the two-column editor
 * width and pairs with `ModalV2TwoColumn`.
 *
 * Every arm keeps the `calc(100vw-2rem)` arm so content can never stretch the
 * panel past the viewport (minus the `mx-4` margins) on narrow screens.
 */
export type ModalV2Size = 'default' | 'medium' | 'wide';

const MODAL_V2_SIZE_CLASSES: Record<ModalV2Size, string> = {
  default: 'max-w-[min(28rem,calc(100vw-2rem))]',
  medium: 'max-w-[min(42rem,calc(100vw-2rem))]',
  wide: 'max-w-[min(1400px,calc(100vw-2rem))]',
};

interface ModalProps {
  isOpen: boolean;
  onClose: () => void;
  children: ReactNode;
  className?: string;
  size?: ModalV2Size;
}

interface ModalContentProps {
  children: ReactNode;
  className?: string;
}

interface ModalHeaderProps {
  children: ReactNode;
  /** Show the close button on a phone too: for a modal whose own actions never close it. */
  closeOnPhone?: boolean;
  className?: string;
}

interface ModalTitleProps {
  children: ReactNode;
  className?: string;
}

interface ModalFooterProps {
  children: ReactNode;
  className?: string;
}

interface ModalTwoColumnProps {
  left: ReactNode;
  right: ReactNode;
  className?: string;
}

// Topmost-modal stack: with stacked modals (confirm above a form) only the
// TOP one may contain focus, or they fight each other.
const modalStack: symbol[] = [];

// Radix popups (Select/DropdownMenu/Popover content) PORTAL out of the panel —
// to <body> or the modal's own portal host — so a dropdown opened from inside
// the modal focuses nodes OUTSIDE the panel.
// Focus landing there is NOT an escape — yanking it back (containFocus /
// reasserts / Tab trap) fights Radix's own item-focus management and strands
// stale `data-highlighted` on items it never got to blur-clean (observed:
// two or three select options painted "hovered" simultaneously). Popper-based
// layers carry `data-radix-popper-content-wrapper`; the default item-aligned
// Select content doesn't, hence the role fallbacks. A layer of our own that is
// not Radix marks itself `data-portaled-layer` (the table filter's floating
// panel, `FiltersDropdown`): it handles its own Escape and Tab.
const isInPortaledLayer = (node: Node | null): boolean =>
  node instanceof Element &&
  node.closest('[data-radix-popper-content-wrapper], [role="listbox"], [role="menu"], [data-portaled-layer]') !== null;

const Modal = forwardRef<HTMLDivElement, ModalProps>(
  ({ isOpen, onClose, children, className, size = 'default' }, ref) => {
    // Keep the modal mounted while the exit animation plays.
    const [isMounted, setIsMounted] = useState(isOpen);
    const [portalHost, setPortalHost] = useState<HTMLDivElement | null>(null);
    // The modal's layer lives on <body>, like Drawer's and Dialog's: rendered in
    // place, an ancestor with a transform, a filter or a backdrop filter (a sticky
    // header, a bottom action bar, an animated card) becomes the containing block
    // of its `position: fixed` layer, and the modal is clipped to that box. Set
    // after mount, so the server renders nothing and hydration matches.
    const [portalTarget, setPortalTarget] = useState<HTMLElement | null>(null);
    /* oxlint-disable-next-line react/set-state-in-effect -- Older than the rule: Oxlint's React Compiler reads
     * components ESLint's gave up on (2026-12-31). Fixing it changes how a live component renders, so do it when
     * you work on this component. */
    useLayoutEffect(() => setPortalTarget(document.body), []);
    const panelRef = useRef<HTMLDivElement | null>(null);
    const restoreFocusRef = useRef<HTMLElement | null>(null);
    const stackIdRef = useRef<symbol>(Symbol('modal'));

    // FOCUS MANAGEMENT — the dialog contract every ModalV2 consumer was
    // missing: focus moves INTO the dialog on open (a modal opened from a
    // Radix dropdown otherwise loses the focus race to the menu's
    // close-restore and focus stays on the page), Tab cycles inside it, and
    // focus returns to the opener on close (`focusReturnTarget`).
    useEffect(() => {
      if (!isOpen) return undefined;
      const stackId = stackIdRef.current;
      modalStack.push(stackId);
      restoreFocusRef.current = focusReturnTarget(document.activeElement as HTMLElement | null);
      const raf = requestAnimationFrame(() => {
        const panel = panelRef.current;
        if (!panel) return;
        // If a consumer already moved focus inside (e.g. a form autofocusing
        // its first field), leave it alone.
        if (panel.contains(document.activeElement)) return;
        panel.focus();
      });
      // CONTAINMENT, not a one-shot: whatever tears down after the dialog
      // opens (a Radix menu restoring/abandoning focus frames later, a
      // removed node dropping focus to body) — if focus leaves the topmost
      // dialog, pull it back. This is what actually wins the multi-frame
      // focus races a single autofocus cannot.
      const containFocus = (event: FocusEvent) => {
        if (modalStack[modalStack.length - 1] !== stackId) return;
        const panel = panelRef.current;
        if (!panel) return;
        const target = event.target as Node | null;
        if (target && (panel.contains(target) || isInPortaledLayer(target))) return;
        panel.focus();
      };
      document.addEventListener('focusin', containFocus);
      // Focus dropped to <body> by NODE REMOVAL (a closing menu unmounting the
      // focused item) dispatches NO focusin — bounded re-asserts cover it.
      const reasserts = [80, 240, 500].map(ms =>
        setTimeout(() => {
          if (modalStack[modalStack.length - 1] !== stackId) return;
          const panel = panelRef.current;
          if (!panel) return;
          if (!panel.contains(document.activeElement) && !isInPortaledLayer(document.activeElement)) panel.focus();
        }, ms),
      );
      return () => {
        cancelAnimationFrame(raf);
        reasserts.forEach(clearTimeout);
        document.removeEventListener('focusin', containFocus);
        const idx = modalStack.lastIndexOf(stackId);
        if (idx !== -1) modalStack.splice(idx, 1);
        restoreFocusRef.current?.focus?.();
      };
    }, [isOpen]);

    // Tab trap: cycle within the panel's focusables.
    useEffect(() => {
      if (!isOpen) return undefined;
      const handleTab = (event: KeyboardEvent) => {
        if (event.key !== 'Tab') return;
        const panel = panelRef.current;
        if (!panel) return;
        // Focus inside a portaled Radix layer (open Select/menu): Tab is that
        // layer's affair — trapping it back into the panel closes nothing and
        // steals focus mid-interaction.
        if (isInPortaledLayer(document.activeElement)) return;
        const focusables = Array.from(
          panel.querySelectorAll<HTMLElement>(
            'a[href], button:not([disabled]), input:not([disabled]):not([type="hidden"]), textarea:not([disabled]), select:not([disabled]), [tabindex]:not([tabindex="-1"])',
          ),
        ).filter(el => el.getAttribute('aria-hidden') !== 'true' && el.offsetParent !== null);
        if (focusables.length === 0) return;
        const first = focusables[0];
        const last = focusables[focusables.length - 1];
        const active = document.activeElement;
        if (event.shiftKey) {
          if (active === first || !panel.contains(active)) {
            event.preventDefault();
            last.focus();
          }
        } else if (active === last || !panel.contains(active)) {
          event.preventDefault();
          first.focus();
        }
      };
      document.addEventListener('keydown', handleTab);
      return () => document.removeEventListener('keydown', handleTab);
    }, [isOpen]);

    useEffect(() => {
      if (isOpen) {
        /* oxlint-disable-next-line react/set-state-in-effect -- Older than the rule: Oxlint's React Compiler reads
         * components ESLint's gave up on (2026-12-31). Fixing it changes how a live component renders, so do it
         * when you work on this component. */
        setIsMounted(true);
        return undefined;
      }
      const timeout = setTimeout(() => setIsMounted(false), ANIMATION_DURATION);
      return () => clearTimeout(timeout);
    }, [isOpen]);

    // Scroll lock via the SAME library Radix primitives use internally
    // (react-remove-scroll is ref-counted and composes with itself). The
    // previous react-aria lock FOUGHT the lock a Radix Select opened inside
    // the modal added on top — body jumped and the page behind went black
    // while the select was open.

    // Escape key (document-level: top-of-stack semantics for modals)
    useEffect(() => {
      if (!isOpen) return undefined;
      const handleKeyDown = (event: KeyboardEvent) => {
        // A nested Radix layer (Select, DropdownMenu) preventDefaults the
        // Escape it consumes — without this check, closing a select inside
        // the modal closed the WHOLE modal. The stack check keeps Escape a
        // topmost-only affair: every open modal registers this listener, so
        // with stacked modals (confirm above a form) one Escape would
        // otherwise close BOTH.
        if (
          event.key === 'Escape' &&
          !event.defaultPrevented &&
          modalStack[modalStack.length - 1] === stackIdRef.current
        ) {
          onClose();
        }
      };

      document.addEventListener('keydown', handleKeyDown);
      return () => document.removeEventListener('keydown', handleKeyDown);
    }, [isOpen, onClose]);

    if (!isMounted || !portalTarget) return null;

    const state = isOpen ? 'open' : 'closed';

    return createPortal(
      // `forwardProps` — RemoveScroll's default is to WRAP its children in a
      // plain <div>. That wrapper is in normal flow, so a modal rendered inside
      // a `flex`/`grid` container with a `gap` became an extra (zero-height)
      // track the moment it opened, shifting every sibling below it down by one
      // gap. Cloning onto the child instead leaves only the `fixed` overlay,
      // which is out of flow and therefore not a flex/grid item at all.
      // The child must stay a single element for `Children.only`.
      <RemoveScroll enabled={isOpen} removeScrollBar={false} forwardProps>
        {/* SOFTWARE KEYBOARD — padding, not a shrunken box. Neither mobile shell
          shrinks the LAYOUT viewport when the keyboard opens (WKWebView keeps
          its frame; Android's window is edge-to-edge so the IME arrives as a
          WindowInsets type), so `inset-0` and every vh/% height keep reporting
          the full screen and this bottom-anchored panel opened entirely BEHIND
          the keyboard. Padding leaves the backdrop full-screen while the flex
          CONTENT box — which is what `items-end` anchors to and what the
          panel's percentage max-height resolves against — stops above it.
          `--of-keyboard-inset` is published by the app (keyboard-inset.ts);
          unset everywhere else, hence the 0px fallback. The 200ms below is
          mirrored there as INSET_TRANSITION_MS — it delays the app's
          scroll-the-focused-field re-assert until this transition settles. */}
        <div
          // `ods-viewport-layer`: a modal follows the window, so a modal opened from a
          // narrow content area takes the window's tokens, not the area's mobile ones.
          className="ods-viewport-layer fixed inset-0 z-[1300] flex items-end justify-center transition-[padding] duration-200 md:items-center"
          style={{ paddingBottom: 'var(--of-keyboard-inset, 0px)' }}
        >
          <div
            data-state={state}
            className={cn(
              'absolute inset-0 bg-ods-overlay backdrop-blur-[2px] md:backdrop-blur-none',
              'duration-200 fill-mode-forwards',
              'data-[state=open]:animate-in data-[state=open]:fade-in-0',
              'data-[state=closed]:animate-out data-[state=closed]:fade-out-0',
              // Hold the hidden end-state until unmount so the backdrop doesn't
              // flash back to full opacity when the animation finishes a frame
              // before the unmount timeout fires.
              'data-[state=closed]:fill-mode-forwards',
            )}
            onClick={onClose}
            aria-hidden="true"
          />
          <div
            ref={node => {
              panelRef.current = node;
              if (typeof ref === 'function') ref(node);
              else if (ref) ref.current = node;
            }}
            tabIndex={-1}
            data-state={state}
            className={cn(
              // A single base utility per size (not md:max-w-*) so consumer
              // max-w-* overrides via className still win at every breakpoint.
              'relative z-10 flex w-full min-w-0 flex-col',
              // The panel is a focus TARGET (tabIndex -1), not a control: focus
              // moves here on open so the dialog owns the keyboard, and the UA
              // then paints its default ring around the whole modal. Opening by
              // click hides it via :focus-visible heuristics, but a modal opened
              // from a URL on page load has no preceding pointer event, so the
              // ring showed on every refresh. Fields inside keep their own rings.
              'outline-none',
              MODAL_V2_SIZE_CLASSES[size],
              'mx-4 mb-4 md:mb-0',
              // dvh, not vh: vh ignores a mobile browser's retracting URL bar, so
              // 90vh already overflowed behind Safari's toolbar. The `100%-2rem`
              // arm resolves against the keyboard-padded wrapper above and caps
              // the panel to what's left of it, less the 1rem `mb-4` and a
              // matching 1rem of breathing room at the top — header and footer
              // stay pinned, ModalV2Content scrolls. min() picks 90dvh on any
              // viewport over 320px tall, so desktop is untouched.
              'max-h-[min(90dvh,100%-2rem)]',
              // `wide` also FIXES the desktop height rather than only capping it:
              // its columns scroll independently, and a height that tracks
              // content makes the panel jump as an entity hydrates in. Mobile
              // keeps the bottom-sheet's content-sized height.
              size === 'wide' && 'md:h-[min(90dvh,100%-2rem)]',
              'bg-ods-bg md:bg-ods-card',
              'rounded-md border border-ods-border shadow-xl',
              'gap-[var(--spacing-system-l)] p-[var(--spacing-system-xl)]',
              'duration-200 fill-mode-forwards',
              'data-[state=open]:animate-in data-[state=open]:fade-in-0',
              'data-[state=open]:slide-in-from-bottom-4 md:data-[state=open]:zoom-in-95 md:data-[state=open]:slide-in-from-bottom-0',
              'data-[state=closed]:animate-out data-[state=closed]:fade-out-0',
              'data-[state=closed]:slide-out-to-bottom-4 md:data-[state=closed]:zoom-out-95 md:data-[state=closed]:slide-out-to-bottom-0',
              // Hold the hidden end-state until unmount so the panel doesn't snap
              // back to opacity/scale 1 for a frame before it unmounts.
              'data-[state=closed]:fill-mode-forwards',
              className,
            )}
            role="dialog"
            aria-modal="true"
          >
            <ModalContext.Provider value={{ onClose }}>
              {/* Menus and tooltips opened inside portal into this layer, so they
                  stack over the panel instead of under the `z-[1300]` overlay. The
                  boundary resets too: a modal follows the window, not the surface
                  it was opened from. */}
              <PortalContainerContext.Provider value={portalHost}>
                <CollisionBoundaryContext.Provider value={null}>
                  <ViewportBreakpoints>{children}</ViewportBreakpoints>
                </CollisionBoundaryContext.Provider>
              </PortalContainerContext.Provider>
            </ModalContext.Provider>
          </div>
          {/* Outside the panel: its open/close zoom is a transform, which would
              anchor the menus' `position: fixed` to the panel. */}
          <div ref={setPortalHost} className="contents" />
        </div>
      </RemoveScroll>,
      portalTarget,
    );
  },
);
Modal.displayName = 'ModalV2';

const ModalContent = forwardRef<HTMLDivElement, ModalContentProps>(({ children, className }, ref) => (
  <div ref={ref} className={cn('min-h-0 flex-1 overflow-y-auto', className)}>
    {children}
  </div>
));
ModalContent.displayName = 'ModalV2Content';

/**
 * The two-column editor body. Use INSTEAD OF `ModalV2Content` (not inside it)
 * on a `size="wide"` modal — it owns the same `flex-1 min-h-0` slot.
 *
 * Scroll model, which is the whole reason this is a component and not a pair
 * of copy-pasted class strings: below `lg` there is ONE column and the outer
 * region scrolls, so a phone behaves exactly like every single-column modal.
 * From `lg` up the outer region is `overflow-hidden` and each column scrolls
 * independently, so a long left column never drags the right one out of view.
 */
const ModalTwoColumn = forwardRef<HTMLDivElement, ModalTwoColumnProps>(({ left, right, className }, ref) => (
  <div ref={ref} className={cn('min-h-0 flex-1 overflow-y-auto lg:overflow-hidden', className)}>
    {/* `lg:grid-rows-[minmax(0,1fr)]` is what makes the columns scroll: an
          implicit `auto` row sizes to the TALLER column, so the columns had no
          bounded height to scroll inside and the outer `overflow-hidden`
          silently clipped them instead. minmax(0,…) also beats the default
          `min-height:auto` on the row, which would otherwise refuse to shrink
          below content height. */}
    <div className="grid grid-cols-1 gap-[var(--spacing-system-xl)] lg:h-full lg:min-h-0 lg:grid-cols-2 lg:grid-rows-[minmax(0,1fr)]">
      <div className="min-h-0 space-y-[var(--spacing-system-lf)] lg:overflow-y-auto lg:pr-[var(--spacing-system-sf)]">
        {left}
      </div>
      <div className="min-h-0 space-y-[var(--spacing-system-lf)] lg:overflow-y-auto lg:pr-[var(--spacing-system-sf)]">
        {right}
      </div>
    </div>
  </div>
));
ModalTwoColumn.displayName = 'ModalV2TwoColumn';

const ModalHeader = forwardRef<HTMLDivElement, ModalHeaderProps>(({ children, closeOnPhone, className }, ref) => {
  const { onClose } = useContext(ModalContext);
  return (
    <div ref={ref} className={cn('flex items-center gap-[var(--spacing-system-sf)]', className)}>
      <div className="flex min-w-0 flex-1 flex-col">{children}</div>
      {onClose && (
        <Button
          variant="bare"
          size="icon-sm"
          type="button"
          onClick={onClose}
          className={cn('shrink-0', !closeOnPhone && 'hidden md:inline-flex')}
          aria-label="Close"
        >
          <XmarkIcon className="text-ods-text-secondary" />
        </Button>
      )}
    </div>
  );
});
ModalHeader.displayName = 'ModalV2Header';

const ModalTitle = forwardRef<HTMLHeadingElement, ModalTitleProps>(({ children, className }, ref) => (
  <h2 ref={ref} className={cn('text-ods-text-primary text-h2', className)}>
    {children}
  </h2>
));
ModalTitle.displayName = 'ModalV2Title';

const ModalFooter = forwardRef<HTMLDivElement, ModalFooterProps>(({ children, className }, ref) => (
  <div ref={ref} className={cn('flex gap-4', className)}>
    {children}
  </div>
));
ModalFooter.displayName = 'ModalV2Footer';

export {
  Modal as ModalV2,
  ModalContent as ModalV2Content,
  ModalFooter as ModalV2Footer,
  ModalHeader as ModalV2Header,
  ModalTitle as ModalV2Title,
  ModalTwoColumn as ModalV2TwoColumn,
};
