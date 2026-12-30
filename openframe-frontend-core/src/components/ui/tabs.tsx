'use client';

import * as TabsPrimitive from '@radix-ui/react-tabs';
import { type ComponentPropsWithoutRef, type ElementRef, forwardRef, type ReactNode } from 'react';

import { cn } from '../../utils/cn';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { TAB_FOCUS_CLASS } from './button/button-styles';
import { useLoadingScope } from './loading-scope';

/**
 * @deprecated Use `TabNavigation` from `components/ui/tab-navigation` — the
 * single canonical tab component (ODS tokens, URL-sync, overflow scroll
 * shadows). This Radix-based `Tabs` set (a duplicate of `components/tabs.tsx`)
 * styles itself with legacy shadcn tokens (`bg-muted`, `text-foreground`,
 * `ring-ring`) that don't exist in ODS and is kept only for un-migrated call
 * sites. Do not use in new code — EXCEPT `variant="admin-rail"`, the sanctioned
 * ODS underline-tab styling for admin config surfaces (see {@link TabsList}).
 */
const Tabs = TabsPrimitive.Root;

export type TabsVariant = 'default' | 'admin-rail';

const TABS_LIST_BASE = 'inline-flex h-10 items-center justify-center rounded-md bg-muted p-1 text-muted-foreground';

/**
 * The admin underline-tab styling, baked in as a variant so call sites never
 * stack these classes themselves: transparent list on a bordered, scrollable
 * rail; accent underline on the active trigger; secondary → primary text on
 * hover. Set `variant="admin-rail"` on BOTH `TabsList` and each `TabsTrigger`.
 */
const tabsListVariantClasses: Record<TabsVariant, string> = {
  default: TABS_LIST_BASE,
  // Applied ON TOP of the base (cn resolves the conflicts) so the variant
  // renders exactly what admin call sites produced by stacking these classes.
  'admin-rail': cn(TABS_LIST_BASE, 'inline-flex h-auto justify-start rounded-none bg-transparent p-0'),
};

const TABS_TRIGGER_BASE =
  'inline-flex items-center justify-center whitespace-nowrap rounded-sm px-3 py-1.5 text-h6 transition-all disabled:pointer-events-none disabled:opacity-50 data-[state=active]:bg-background data-[state=active]:text-foreground data-[state=active]:shadow-sm';

const tabsTriggerVariantClasses: Record<TabsVariant, string> = {
  default: cn(TABS_TRIGGER_BASE, TAB_FOCUS_CLASS),
  'admin-rail': cn(
    TABS_TRIGGER_BASE,
    'rounded-none border-b-2 border-transparent',
    'data-[state=active]:border-ods-accent data-[state=active]:bg-transparent',
    'whitespace-nowrap px-[var(--spacing-system-l)] py-[var(--spacing-system-sf)] text-h4',
    'text-ods-text-secondary data-[state=active]:text-ods-text-primary',
    'transition-colors hover:text-ods-text-primary',
    // Disabled tabs stay visible but inert.
    'disabled:cursor-not-allowed disabled:opacity-40 disabled:hover:text-ods-text-secondary',
    // Focus is the tab's hover look, never the base's ring (see TAB_FOCUS_CLASS).
    TAB_FOCUS_CLASS,
  ),
};

/** The bordered rail `admin-rail` lists sit on, scrollable when tabs overflow. */
const ADMIN_RAIL_WRAPPER_CLASS = 'w-full border-b border-ods-border overflow-x-auto';

interface TabsListProps extends ComponentPropsWithoutRef<typeof TabsPrimitive.List> {
  /**
   * `admin-rail` renders the ODS underline-tab list AND wraps it in the
   * bordered, horizontally-scrollable rail — no extra wrapper div needed at
   * the call site.
   */
  variant?: TabsVariant;
}

/** @deprecated for `variant="default"` — use `TabNavigation`. `variant="admin-rail"` is the sanctioned admin tabs styling. See {@link Tabs}. */
const TabsList = forwardRef<ElementRef<typeof TabsPrimitive.List>, TabsListProps>(
  ({ className, variant = 'default', ...props }, ref) => {
    const list = <TabsPrimitive.List ref={ref} className={cn(tabsListVariantClasses[variant], className)} {...props} />;
    if (variant === 'admin-rail') {
      return <div className={ADMIN_RAIL_WRAPPER_CLASS}>{list}</div>;
    }
    return list;
  },
);
TabsList.displayName = TabsPrimitive.List.displayName;

interface TabsTriggerProps extends ComponentPropsWithoutRef<typeof TabsPrimitive.Trigger> {
  /** Match the `variant` set on the surrounding `TabsList`. */
  variant?: TabsVariant;
  /** What the tab says while it is read, for a label known only in part (a name whose count is still to come: the name
   *  and a bar). Default: a string label as it is, a bar for any other. */
  loadingLabel?: ReactNode;
}

/** @deprecated for `variant="default"` — use `TabNavigation`. `variant="admin-rail"` is the sanctioned admin tabs styling. See {@link Tabs}. */
const TabsTrigger = forwardRef<ElementRef<typeof TabsPrimitive.Trigger>, TabsTriggerProps>(
  ({ className, variant = 'default', loadingLabel, children, ...props }, ref) => {
    const loading = useLoadingScope();
    return (
      <TabsPrimitive.Trigger
        ref={ref}
        className={cn(tabsTriggerVariantClasses[variant], className)}
        {...props}
        // In a loading scope the tab is its skeleton: the same trigger, so the active one keeps its look, but inert
        // (and never faded as a disabled one: its gate may still be out).
        {...(loading && { 'aria-hidden': true, inert: true, disabled: false })}
      >
        {loading ? (loadingLabel ?? tabSkeletonLabel(children, variant)) : children}
      </TabsPrimitive.Trigger>
    );
  },
);
TabsTrigger.displayName = TabsPrimitive.Trigger.displayName;

/** The label's type step per variant: the step its trigger's classes set. */
const TRIGGER_LABEL_TYPE: Record<TabsVariant, 'h4' | 'h6'> = { default: 'h6', 'admin-rail': 'h4' };

/** A tab's label while it is read: a tab name the page states (a string) as it is, any other label a bar. */
function tabSkeletonLabel(label: ReactNode, variant: TabsVariant) {
  if (typeof label === 'string' && label !== '') return label;
  return <TextLineSkeleton as="span" type={TRIGGER_LABEL_TYPE[variant]} className="w-20" />;
}

/** @deprecated Use `TabNavigation` from `components/ui/tab-navigation`. See {@link Tabs}. */
const TabsContent = forwardRef<
  ElementRef<typeof TabsPrimitive.Content>,
  ComponentPropsWithoutRef<typeof TabsPrimitive.Content>
>(({ className, ...props }, ref) => (
  <TabsPrimitive.Content
    ref={ref}
    className={cn(
      'mt-2 ring-offset-background focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2',
      className,
    )}
    {...props}
  />
));
TabsContent.displayName = TabsPrimitive.Content.displayName;

export { Tabs, TabsList, TabsTrigger, TabsContent };
