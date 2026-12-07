'use client';

import { type ReactNode, isValidElement } from 'react';
import { useDocumentTheme } from '../../hooks/ui/use-document-theme';
import { cn } from '../../utils/cn';
import type { NamedIconTheme } from '../../utils/named-icon';
import { EntityIcon, type EntityIconValue } from '../icon-display';
import { UnifiedSkeleton } from '../loading/unified-skeleton';
import { Button } from '../ui/button';
import { loadingItemProps, useLoadingScope } from '../ui/loading-scope';
import { Tag } from '../ui/tag';

// =============================================================================
// Types
// =============================================================================

/** Accent tint for quick-action chip icons: a named token (`'pink'`/`'cyan'`,
 *  or `'grey'`: the shell's grey for icons on its panels, ODS v2 system
 *  greys/grey) or ANY CSS color value coming from admin config
 *  (agent/persona `icon_props.color`). */
export type QuickActionAccent = 'pink' | 'cyan' | 'grey' | (string & {});

/** THE built-in agent→accent pairs ({@link getAgentAccent} derives from it). */
const AGENT_ACCENTS = { fae: 'pink', mingo: 'cyan' } as const;

/**
 * FALLBACK-ONLY agent→accent mapping (fae→pink, mingo→cyan) for the built-in
 * agents when nothing is configured. A color configured on the entity itself —
 * the quick action's `iconProps.color`, or the agent/persona identity
 * `icon_props.color` — always wins over this map; callers must resolve the
 * configured value first and only fall back here. Never re-inline the slug
 * comparison elsewhere.
 */
export function getAgentAccent(slug: string | null | undefined): QuickActionAccent | undefined {
  return slug === 'fae' || slug === 'mingo' ? AGENT_ACCENTS[slug] : undefined;
}

/** Admin-configured identity color (`icon_props.color` on the agent/persona
 *  row) → chip accent. Undefined when the identity doesn't set one. */
export function accentFromIdentityIcon(
  icon: { props?: Record<string, unknown> | null } | null | undefined,
): QuickActionAccent | undefined {
  const color = icon?.props?.color;
  return typeof color === 'string' && color.length > 0 ? color : undefined;
}

/**
 * Declarative icon for a quick-action chip, resolved 100% by `<EntityIcon>`
 * (url → fae/mingo `AgentMark` → icons-v2 glyph → file fallback):
 * - "agent format" — `{ name: 'fae' }` / `{ name: 'mingo' }` renders the
 *   packaged agent mark (fills the chip's icon box; `accent` is ignored — the
 *   marks carry their own colors).
 * - "config format" — `{ name, url, props, accent }` renders the
 *   admin-configured icon; `accent` tints registry glyphs via a
 *   `text-ods-flamingo-*` class on `currentColor`.
 *
 * If `props.color` is set it wins over `accent` — the accent is a class tint
 * on `currentColor`, the prop is an explicit fill (EntityIcon spreads `props`
 * onto the glyph last).
 */
export interface QuickActionIconSpec extends EntityIconValue {
  accent?: QuickActionAccent;
  /** Glyph size in px. Defaults to 16 (the chip design's config-icon size);
   *  agent marks size via the icon box instead. */
  size?: number;
  /** The image for each host theme, when the icon came as images drawn per theme (an MCP result's `icons`): the chip
   *  draws the one for the page's theme (`data-theme` on `<html>`), else `url`. */
  themeUrls?: Partial<Record<NamedIconTheme, string>>;
}

/** The image a spec draws on a page of `theme`: that theme's own, else its `url`. */
export function quickActionIconUrl(spec: QuickActionIconSpec, theme: NamedIconTheme): string | null | undefined {
  return spec.themeUrls?.[theme] ?? spec.url;
}

const ACCENT_CLASS: Record<string, string> = {
  pink: 'text-ods-flamingo-pink',
  cyan: 'text-ods-flamingo-cyan',
  grey: 'text-ods-text-panel-secondary',
};

/**
 * The tint an accent gives a glyph drawn in `currentColor`: a named token's text class, or an admin-configured CSS
 * color as the glyph's `color`. Nothing for no accent: the glyph keeps the tag's text color.
 */
export function quickActionAccentTint(accent: QuickActionAccent | undefined): { className?: string; color?: string } {
  if (!accent) return {};
  const className = ACCENT_CLASS[accent];
  return className ? { className } : { color: accent };
}

/** A spec is a plain data object, never a React element — so any non-element,
 *  non-array object is a spec; strings, elements, fragments, and ReactNode
 *  ARRAYS stay ReactNode. */
export function isQuickActionIconSpec(icon: ReactNode | QuickActionIconSpec | undefined): icon is QuickActionIconSpec {
  return typeof icon === 'object' && icon !== null && !Array.isArray(icon) && !isValidElement(icon);
}

/** Resolve a chip `icon` prop to a renderable node. Specs go through
 *  `<EntityIcon>`; ReactNodes pass through untouched. */
export function renderQuickActionIcon(icon: ReactNode | QuickActionIconSpec | undefined): ReactNode {
  if (!isQuickActionIconSpec(icon)) {
    return icon;
  }
  const spec = icon;
  if (!spec.name && !spec.url) return undefined;
  if (spec.themeUrls) return <ThemedQuickActionIcon spec={spec} />;
  return <QuickActionSpecIcon spec={spec} url={spec.url} />;
}

/** A spec drawn per host theme: the page's theme picks its image, and a theme switch redraws it. */
function ThemedQuickActionIcon({ spec }: { spec: QuickActionIconSpec }) {
  const theme = useDocumentTheme();
  return <QuickActionSpecIcon spec={spec} url={quickActionIconUrl(spec, theme)} />;
}

function QuickActionSpecIcon({ spec, url }: { spec: QuickActionIconSpec; url: string | null | undefined }) {
  // Named brand tokens tint via a text class on `currentColor`; any other
  // accent value is an admin-configured CSS color, delivered as the glyph's
  // DEFAULT `color` prop — an explicit per-action `props.color` (spread after)
  // still wins.
  const tint = quickActionAccentTint(spec.accent);
  const props = tint.color ? { color: tint.color, ...(spec.props ?? {}) } : spec.props;
  return <EntityIcon icon={{ name: spec.name, url, props }} size={spec.size ?? 16} className={tint.className} />;
}

/**
 * Compact category/status affix rendered INSIDE the chip at the label's
 * leading edge (Atlassian-lozenge / M3 leading-slot pattern — category as
 * text, never color alone). `className` drives the text color (e.g.
 * `text-ods-warning`); the tinted background derives from `currentColor`,
 * so one utility styles both.
 */
export interface QuickActionChipLozenge {
  label: ReactNode;
  className?: string;
}

// =============================================================================
// Themes
// =============================================================================

/**
 * A caller-supplied chip theme — the accent (and optional classification
 * lozenge) for "who does this work". The lib deliberately ships NO theme
 * registry and NO fallbacks: agent colors are server-configured (resolve via
 * {@link accentFromIdentityIcon} on the agent row's `icon_props.color`, or
 * {@link getAgentAccent} for the built-in agents) and category pairs are
 * product decisions — the CONSUMER defines its specs and injects them, per
 * chip or as a wall default.
 */
export interface QuickActionThemeSpec {
  /** Chip icon tint ({@link QuickActionAccent}: brand token or CSS color). */
  accent: QuickActionAccent;
  /** Classification affix rendered inside the chip (category themes). */
  lozenge?: QuickActionChipLozenge;
}

/** Resolve a chip label + optional lozenge to the Tag label node. */
function composeChipLabel(label: ReactNode, lozenge: QuickActionChipLozenge | undefined): ReactNode {
  if (!lozenge) return label;
  return (
    <>
      <span
        className={cn(
          // -translate-y-[1px]: align-middle centers on x-height, but the chip
          // labels are uppercase (no descenders), so the lozenge reads ~1px low
          // against the caps' optical center (measured 9.1px above / 6.9px
          // below in the 32px Tag). Keep QuickActionChipSkeleton's lozenge bar
          // offset in lockstep.
          'mr-2 inline-flex -translate-y-[1px] items-center rounded px-[5px] py-[3px] align-middle font-bold uppercase text-h6',
          lozenge.className,
        )}
        style={{ background: 'color-mix(in srgb, currentColor 14%, transparent)' }}
      >
        {lozenge.label}
      </span>
      {label}
    </>
  );
}

export interface QuickActionChipButtonProps {
  label: ReactNode;
  /** Icon: a declarative {@link QuickActionIconSpec} (preferred — unified
   *  EntityIcon resolution) or a pre-rendered ReactNode. */
  icon?: ReactNode | QuickActionIconSpec;
  /** Caller-supplied {@link QuickActionThemeSpec}: supplies the icon accent
   *  when the icon spec doesn't carry its own, and the lozenge when `lozenge`
   *  is `true`. Explicit values always win over the theme. */
  theme?: QuickActionThemeSpec;
  /** {@link QuickActionChipLozenge} at the label's leading edge (e.g. an
   *  IT/SEC classification affix). `true` renders the `theme`'s lozenge. */
  lozenge?: QuickActionChipLozenge | boolean;
  /** `'primary'` = accent (yellow) chip, `'outline'` = bordered chip (default),
   *  `'question'` = a bordered chip whose label is a SENTENCE in the case it was
   *  written in (a question to ask the assistant), not an uppercase task label. */
  variant?: 'primary' | 'outline' | 'question';
  /** Active single-select state (Figma "Feature Item" active): renders the
   *  Tag's `selected` variant (pink border + pink-secondary fill), overriding
   *  `variant`. Used by chip groups acting as tabs (OpenFrame categories). */
  selected?: boolean;
  /** Accent for the `selected` skin: `'cyan'` uses the cyan twin, anything else
   *  (default) uses pink. Lets an agent's chip group match its own theme accent
   *  (fae pink / mingo cyan) instead of the fixed pink. */
  selectedAccent?: QuickActionAccent;
  /** Chip scale, forwarded to `Tag` — `'large'` is the Figma "Feature Item"
   *  48px chip (h3 bold label, 24px icon box); `'compact'` is the 28px tag the
   *  chat's quick actions row draws. Default `'default'` (32px). */
  size?: 'default' | 'large' | 'compact';
  /** The label wraps onto more lines instead of ending in "…" (the `Tag`'s `wrap`): for chips stacked in a column,
   *  where each is a task's name. A row of chips keeps one line. */
  wrap?: boolean;
  onSelect?: () => void;
  /** Pointer/keyboard focus enters the chip — e.g. preview the full prompt. */
  onHoverStart?: () => void;
  /** Pointer/keyboard focus leaves the chip — e.g. restore the composer. */
  onHoverEnd?: () => void;
  /** `false` renders a plain non-focusable `<Tag>` (decorative use: marquee
   *  strips, table cells). Default `true`. */
  interactive?: boolean;
  className?: string;
  /** The chip's label is still being read: the chip draws its {@link QuickActionChipSkeleton} (same box). In a loading
   *  scope it does the same. */
  loading?: boolean;
  /** While loading, the label placeholder's width in `ch` (see {@link QuickActionChipSkeletonProps.labelCh}). */
  labelCh?: number;
  /** The list's markers (`data-loading-item`), forwarded in both forms. */
  [marker: `data-${string}`]: unknown;
}

// =============================================================================
// Skeleton
// =============================================================================

interface QuickActionChipSkeletonProps {
  /** Label placeholder width in `ch` of the chip's own font — vary per item
   *  for a realistic spread. Default 16. */
  labelCh?: number;
  /** Reserve the leading-icon slot (default true — most chips carry one). */
  icon?: boolean;
  /** Reserve the leading lozenge affix slot. */
  lozenge?: boolean;
  /** Chip scale — MUST match the loaded chips' `size` or the swap jumps. */
  size?: 'default' | 'large' | 'compact';
  /** `'question'`: the placeholder of a `variant="question"` chip (its height and padding). */
  variant?: 'outline' | 'question';
  className?: string;
  /** The list's markers (`data-loading-item`), forwarded like the loaded chip's. */
  [marker: `data-${string}`]: unknown;
}

/**
 * Loading placeholder for {@link QuickActionChipButton} — renders the REAL
 * `Tag` (same height, padding, border, radius, icon box) with `UnifiedSkeleton`
 * bars (as spans, so they stay valid phrasing content inside the Tag's label
 * span) in the icon/lozenge/label slots, so a skeleton chip is 1:1 with a loaded chip by
 * construction. Use anywhere quick actions stream in (chat empty states,
 * marketing walls, deck panels).
 */
function QuickActionChipSkeleton({
  labelCh = 16,
  icon = true,
  lozenge = false,
  size = 'default',
  variant = 'outline',
  className,
  ...props
}: QuickActionChipSkeletonProps) {
  const question = variant === 'question';
  return (
    <Tag
      {...loadingItemProps(props)}
      variant="outline"
      size={question ? 'sentence' : size}
      className={cn(question && 'max-w-full', className)}
      icon={
        icon && !question ? (
          <UnifiedSkeleton as="span" aria-hidden className={size === 'large' ? 'block size-5' : 'block size-4'} />
        ) : undefined
      }
      label={
        <>
          {lozenge && (
            <UnifiedSkeleton as="span" aria-hidden className="mr-2 inline-block h-[16px] w-[26px] translate-y-[2px]" />
          )}
          <UnifiedSkeleton
            as="span"
            aria-hidden
            className="inline-block h-[0.9em] translate-y-[0.08em]"
            width={`${labelCh}ch`}
          />
        </>
      }
    />
  );
}

// =============================================================================
// Component
// =============================================================================

/**
 * The unified quick-action chip — Figma chip anatomy (card bg, border, mono
 * uppercase label) via the `Tag` outline/primary variants, with icon
 * resolution owned by `<EntityIcon>` in two formats (config icon w/ agent
 * accent, or fae/mingo agent mark). Used by every chat empty state
 * (guide / mingo / ai-agent), the marketing marquee strips, and the ROI
 * table task cells.
 */
export function QuickActionChipButton({
  label,
  icon,
  theme,
  lozenge,
  variant = 'outline',
  selected = false,
  selectedAccent,
  size = 'default',
  wrap = false,
  onSelect,
  onHoverStart,
  onHoverEnd,
  interactive = true,
  className,
  loading: loadingProp = false,
  labelCh,
  ...props
}: QuickActionChipButtonProps) {
  // ONE switch: in a page's loading state, or while the host reads the label, the chip is its skeleton (same box).
  const loading = useLoadingScope() || loadingProp;
  const markers = loadingItemProps(props);
  if (loading)
    return (
      <QuickActionChipSkeleton
        {...markers}
        labelCh={labelCh}
        icon={icon != null}
        lozenge={!!lozenge}
        size={size}
        variant={variant === 'question' ? 'question' : 'outline'}
        className={className}
      />
    );
  // The theme's accent only fills the gap — an icon spec's own accent
  // (admin-configured per-action color) always wins.
  const themedIcon = theme && isQuickActionIconSpec(icon) && !icon.accent ? { ...icon, accent: theme.accent } : icon;
  const resolvedLozenge = lozenge === true ? theme?.lozenge : lozenge === false ? undefined : lozenge;
  const resolvedIcon = renderQuickActionIcon(themedIcon);
  const resolvedLabel = composeChipLabel(label, resolvedLozenge);
  const question = variant === 'question';
  const tagVariant = selected
    ? selectedAccent === 'cyan'
      ? 'selectedCyan'
      : 'selected'
    : question
      ? 'outline'
      : variant;
  const tagSize = question ? 'sentence' : size;
  if (!interactive) {
    return (
      <Tag
        {...markers}
        variant={tagVariant}
        size={tagSize}
        wrap={wrap}
        icon={resolvedIcon}
        label={resolvedLabel}
        className={className}
      />
    );
  }
  return (
    <Button
      variant="card"
      {...markers}
      type="button"
      onClick={onSelect}
      onMouseEnter={onHoverStart}
      onMouseLeave={onHoverEnd}
      onFocus={onHoverStart}
      onBlur={onHoverEnd}
      aria-pressed={selected || undefined}
      className={cn(
        // A question may be longer than a narrow column: it shrinks and clips there, read from its start.
        question || wrap ? 'w-auto min-w-0 max-w-full' : 'w-auto shrink-0',
        // The row's tag is exactly the tag's height: as a block, the button adds the line's descender under it.
        size === 'compact' && 'flex',
        className,
      )}
    >
      <Tag
        variant={tagVariant}
        size={tagSize}
        wrap={wrap}
        icon={resolvedIcon}
        label={resolvedLabel}
        className={question || wrap ? 'max-w-full' : undefined}
      />
    </Button>
  );
}

// =============================================================================
// Chip data shape + data→button mapper
// =============================================================================

/**
 * THE quick-action chip DATA shape — one declarative description of a chip that
 * every quick-action surface builds (chat empty states, {@link QuickActionWall},
 * {@link QuickActionMarquee}). Maps 1:1 to {@link QuickActionChipButton} props
 * via {@link QuickActionChipFromData}, so adding a chip capability means editing
 * exactly these two.
 */
export interface QuickActionChip {
  /** Stable React key + menu-item id. */
  id: string;
  label: string;
  /** Pre-rendered node OR a declarative {@link QuickActionIconSpec} (resolved
   *  via the unified `<EntityIcon>` path). */
  icon?: ReactNode | QuickActionIconSpec;
  /** Caller-supplied {@link QuickActionThemeSpec} (accent + optional
   *  lozenge) — per-chip so mixed walls (interleaved IT/SEC streams) work.
   *  The lib ships no theme registry; consumers define their own specs. */
  theme?: QuickActionThemeSpec;
  /** Classification affix at the label's leading edge; `true` = the theme's. */
  lozenge?: QuickActionChipLozenge | boolean;
  /** `'primary'` = accent (yellow) chip, `'outline'` = bordered chip (default). */
  variant?: 'primary' | 'outline';
  /** Active single-select state — renders the accented `selected` skin
   *  (overrides `variant`). */
  selected?: boolean;
  /** Accent for the `selected` skin (`'cyan'` = cyan twin, else pink). */
  selectedAccent?: QuickActionAccent;
  onSelect?: () => void;
  /** Pointer/keyboard focus enters the chip — e.g. preview the full prompt in
   *  the composer. */
  onHoverStart?: () => void;
  /** Pointer/keyboard focus leaves the chip — e.g. restore the composer. */
  onHoverEnd?: () => void;
}

/**
 * THE {@link QuickActionChip}-data → {@link QuickActionChipButton} mapper —
 * one prop-plumbing spelling shared by every chat empty state, `QuickActionWall`,
 * and `QuickActionMarquee` (adding a chip field means editing exactly here).
 * `defaultTheme`/`defaultLozenge` fill gaps for wall-level theming;
 * `interactive={false}` renders the decorative Tag form (loop-clone copies).
 */
export function QuickActionChipFromData({
  chip,
  defaultTheme,
  defaultLozenge,
  interactive = true,
  size,
  wrap,
  className,
  ...props
}: {
  chip: QuickActionChip;
  defaultTheme?: QuickActionThemeSpec;
  defaultLozenge?: boolean;
  interactive?: boolean;
  /** See {@link QuickActionChipButtonProps.size}. */
  size?: QuickActionChipButtonProps['size'];
  /** See {@link QuickActionChipButtonProps.wrap}: a property of the wall's layout, never of one chip. */
  wrap?: boolean;
  className?: string;
  /** The list's markers (`data-loading-item`), forwarded to the chip. */
  [marker: `data-${string}`]: unknown;
}) {
  return (
    <QuickActionChipButton
      {...loadingItemProps(props)}
      label={chip.label}
      icon={chip.icon}
      theme={chip.theme ?? defaultTheme}
      lozenge={chip.lozenge ?? (defaultLozenge || undefined)}
      variant={chip.variant ?? 'outline'}
      selected={chip.selected}
      selectedAccent={chip.selectedAccent}
      onSelect={chip.onSelect}
      onHoverStart={chip.onHoverStart}
      onHoverEnd={chip.onHoverEnd}
      interactive={interactive}
      size={size}
      wrap={wrap}
      className={className}
    />
  );
}
