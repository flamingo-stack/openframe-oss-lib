import containerQueries from '@tailwindcss/container-queries';
import type { Config } from 'tailwindcss';
import tailwindcssAnimate from 'tailwindcss-animate';
import plugin from 'tailwindcss/plugin';
import { SKELETON_SURFACE_MARKER, SKELETON_SURFACE_UTILITIES } from './src/components/ui/skeleton-surface';
import { DRAG_AND_DROP_MEDIA, LAYOUT_STEPS } from './src/styles/layout-steps';

const odsTypographyPlugin = plugin(({ addUtilities }) => {
  addUtilities({
    '.text-h1': {
      fontFamily: 'var(--font-h1-family)',
      fontWeight: 'var(--font-h1-weight)',
      fontSize: 'var(--font-size-h1-title)',
      lineHeight: 'var(--font-line-space-h1-main-title)',
      letterSpacing: '-0.02em',
    },
    '.text-h2': {
      fontFamily: 'var(--font-h2-family)',
      fontWeight: 'var(--font-h2-weight)',
      fontSize: 'var(--font-size-h2-sub-title)',
      lineHeight: 'var(--font-line-space-h2-sub-title)',
      letterSpacing: '-0.02em',
    },
    '.text-h3': {
      fontFamily: 'var(--font-h3-family)',
      fontWeight: 'var(--font-h3-weight)',
      fontSize: 'var(--font-size-h3-body)',
      lineHeight: 'var(--font-line-space-h3-body)',
      letterSpacing: '-0.02em',
    },
    '.text-h4': {
      fontFamily: 'var(--font-h4-family)',
      fontWeight: 'var(--font-h4-weight)',
      fontSize: 'var(--font-size-h4-body)',
      lineHeight: 'var(--font-line-space-h4-body)',
    },
    // ODS v2 "h4 - body" (DM Sans medium, font size / line space h3 - body:
    // 16/20, 14/20 on a phone) — the three-column shell's body text (the user's
    // name, a column's title). Its own tokens until the typography sync moves
    // text-h3/h4 off their older 18/24.
    '.text-shell-body': {
      fontFamily: 'var(--font-h4-family)',
      fontWeight: 'var(--font-h4-weight)',
      fontSize: 'var(--font-size-shell-body)',
      lineHeight: 'var(--font-line-space-shell-body)',
    },
    '.text-h5': {
      fontFamily: 'var(--font-h5-family)',
      fontWeight: 'var(--font-h5-weight)',
      fontSize: 'var(--font-size-h5-caption)',
      lineHeight: 'var(--font-line-space-h5-caption)',
      textTransform: 'uppercase',
      letterSpacing: '-0.02em',
    },
    '.text-h6': {
      fontFamily: 'var(--font-h6-family)',
      fontWeight: 'var(--font-h6-weight)',
      fontSize: 'var(--font-size-h6-caption)',
      lineHeight: 'var(--font-line-space-h6-caption)',
    },
    // Monospace body/code text (commands, ids, paths, code blocks): the ODS mono family
    // at the h6 responsive scale, no transform, neutral letter-spacing (unlike
    // text-h5's uppercase -0.02em label styling).
    '.text-code': {
      fontFamily: 'var(--font-family-mono)',
      fontWeight: 'var(--font-weight-medium)',
      fontSize: 'var(--font-size-h6-caption)',
      lineHeight: 'var(--font-line-space-h6-caption)',
    },
    // BRAND WORDMARKS ONLY — the platform name beside a logo in a header or
    // footer. The heading family bold at the h5-caption scale, which is exactly what
    // every hand-written wordmark override spelled before this composite.
    '.text-wordmark': {
      fontFamily: 'var(--font-family-heading)',
      fontWeight: 'var(--font-weight-bold)',
      fontSize: 'var(--font-size-h5-caption)',
      lineHeight: 'var(--font-line-space-h5-caption)',
      textTransform: 'none',
      letterSpacing: '0',
    },
    // Badge / stamp SCALE — size only, deliberately NOT a composite: it
    // carries no family, weight or casing, so it composes with whatever the
    // badge already sets (h5 tokens on StatusBadge, DM Sans on Badge). Use it
    // for badges and chips instead of a raw `text-[10px]`; it is a component
    // token, not a step in the h1-h6 scale.
    '.text-badge': {
      fontSize: 'var(--font-size-badge)',
      lineHeight: 'var(--font-line-space-badge)',
    },
  });
});

/**
 * Content-area breakpoints: `content-md:` and friends apply by the width of the
 * nearest `.ods-content-area`, not the viewport. Each step is the viewport
 * step less the navigation sidebar (`sm` is phone-only, where there is none),
 * so a page with nothing docked beside it switches where it did before.
 *
 * Outside a content area (apps without a side panel, overlays portalled to
 * <body>) each falls back to its viewport step, so a component can switch to
 * them without changing anywhere else it renders. So does everything under an
 * `.ods-viewport-layer`: a modal or drawer that renders inside the content
 * area but follows the window.
 *
 * Registered `max-*` first and then ascending, like Tailwind's own screens, so
 * a wider step wins over a narrower one on the same property.
 */
const CONTENT_STEPS = Object.entries(LAYOUT_STEPS).map(([name, step]) => ({ name, ...step }));

const odsContentAreaPlugin = plugin(({ addVariant }) => {
  const viewportLayer = '.ods-viewport-layer, .ods-viewport-layer *';
  const byContent = `&:where(:not(${viewportLayer}))`;
  const byViewport = `&:where(:not(.ods-content-area *), ${viewportLayer})`;
  for (const { name, content, viewport } of CONTENT_STEPS) {
    if (name !== 'md' && name !== 'lg') continue;
    addVariant(`content-max-${name}`, [
      `@container ods-content not (min-width: ${content}px) { ${byContent} }`,
      `@media not all and (min-width: ${viewport}px) { ${byViewport} }`,
    ]);
  }
  for (const { name, content, viewport } of CONTENT_STEPS) {
    addVariant(`content-${name}`, [
      `@container ods-content (min-width: ${content}px) { ${byContent} }`,
      `@media (min-width: ${viewport}px) { ${byViewport} }`,
    ]);
  }
});

/**
 * `can-drag:` applies where a list reorders by dragging, `no-drag:` everywhere else: the CSS side of
 * `useDragAndDropEnabled`. The server cannot know the pointer, so a row it renders carries both reorder controls and
 * these pick the one to show before the app starts (`useReorderControls`).
 */
const odsDragAndDropPlugin = plugin(({ addVariant }) => {
  addVariant('no-drag', `@media not all and ${DRAG_AND_DROP_MEDIA}`);
  addVariant('can-drag', `@media ${DRAG_AND_DROP_MEDIA}`);
});

/**
 * The skeleton surface as one class (`SKELETON_SURFACE_CLASS`, `components/ui/skeleton-surface.ts`): the pulse and the
 * skeleton token, still under reduced motion, and still inside another surface (it pulses with its parent). A
 * component, so a utility in the same class list (`bg-transparent`, `animate-none`) still wins over it.
 */
const odsSkeletonPlugin = plugin(({ addComponents }) => {
  const surface = `.${SKELETON_SURFACE_MARKER}`;
  addComponents({
    [surface]: {
      [`@apply ${SKELETON_SURFACE_UTILITIES}`]: {},
      '@media (prefers-reduced-motion: reduce)': { animation: 'none' },
    },
    [`${surface} ${surface}`]: { animation: 'none' },
  });
});

/**
 * Make Tailwind opacity modifiers (`bg-ods-error/10`, `hover:bg-ods-accent/90`, …)
 * actually work on var()-based ODS tokens. Without `<alpha-value>` in the color
 * definition Tailwind v3 silently generates NOTHING for `ods-*\/N` classes — the
 * element loses that declaration entirely. `color-mix` keeps un-suffixed classes
 * visually identical (a 100% mix is the color itself) while letting the modifier
 * scale the alpha.
 */
const withAlphaValue = (color: string) => `color-mix(in srgb, ${color} calc(<alpha-value> * 100%), transparent)`;

type ColorTree = { [key: string]: string | ColorTree };
const withAlphaSupport = (tree: ColorTree): ColorTree =>
  Object.fromEntries(
    Object.entries(tree).map(([key, value]) => [
      key,
      typeof value === 'string' ? withAlphaValue(value) : withAlphaSupport(value),
    ]),
  );

/**
 * The yellow tokens (a platform's accent, its links, warnings) as TEXT: mixed with `--text-shade` of black, 0% in the
 * dark theme and enough in the light one to be read on a white page (ods-colors.css). Fills keep the token as it is.
 */
const asText = (tree: ColorTree): ColorTree =>
  Object.fromEntries(
    Object.entries(tree).map(([key, value]) => [
      key,
      typeof value === 'string' ? `color-mix(in srgb, black var(--text-shade), ${value})` : asText(value),
    ]),
  );

const config: Config = {
  content: ['./src/**/*.{js,ts,jsx,tsx}'],
  safelist: [
    // Dynamically generated classes for table hide/show functionality
    'hidden',
    'md:hidden',
    'lg:hidden',
    'md:flex',
    'lg:flex',
    // ...and their content-area forms (DataTable `hideAt`)
    ...['md', 'lg', 'xl', '2xl'].flatMap(step => [`content-${step}:hidden`, `content-${step}:flex`]),
  ],
  theme: {
    container: {
      center: true,
      padding: '2rem',
      screens: {
        '2xl': '1400px',
      },
    },
    extend: {
      colors: {
        // Shadcn/ui base colors (keep for compatibility)
        border: 'hsl(var(--border))',
        input: 'hsl(var(--input))',
        ring: 'hsl(var(--ring))',
        background: 'hsl(var(--background))',
        foreground: 'hsl(var(--foreground))',
        primary: {
          DEFAULT: 'hsl(var(--primary))',
          foreground: 'hsl(var(--primary-foreground))',
        },
        secondary: {
          DEFAULT: 'hsl(var(--secondary))',
          foreground: 'hsl(var(--secondary-foreground))',
        },
        destructive: {
          DEFAULT: 'hsl(var(--destructive))',
          foreground: 'hsl(var(--destructive-foreground))',
        },
        muted: {
          DEFAULT: 'hsl(var(--muted))',
          foreground: 'hsl(var(--muted-foreground))',
        },
        accent: {
          DEFAULT: 'hsl(var(--accent))',
          foreground: 'hsl(var(--accent-foreground))',
        },
        popover: {
          DEFAULT: 'hsl(var(--popover))',
          foreground: 'hsl(var(--popover-foreground))',
        },
        card: {
          DEFAULT: 'hsl(var(--card))',
          foreground: 'hsl(var(--card-foreground))',
        },

        // =================================================
        // ODS (Open Design System) COLORS
        // =================================================
        // Single nested structure: generates bg-ods-*, text-ods-*, border-ods-* utilities
        ods: withAlphaSupport({
          // Backgrounds
          bg: 'var(--color-bg)',
          card: 'var(--color-bg-card)',
          overlay: 'var(--color-bg-overlay)',
          skeleton: 'var(--color-bg-skeleton)',
          'bg-hover': 'var(--color-bg-hover)',
          'bg-active': 'var(--color-bg-active)',
          'bg-surface': 'var(--color-bg-surface)',
          'bg-surface-hover': 'var(--color-bg-surface-hover)',
          'bg-surface-active': 'var(--color-bg-surface-active)',
          // Light surface on a dark UI — the semantic token existed with no utility.
          'bg-inverted': 'var(--color-bg-inverted)',
          'card-hover': 'var(--color-bg-hover)',
          divider: 'var(--color-divider)',
          // The three-column shell's sidebars (ODS v2 backgrounds/panel).
          panel: 'var(--color-bg-panel)',
          // The deepest ground (ODS v2 backgrounds/openframe-background), never tinted by a surface.
          'bg-base': 'var(--color-bg-base)',
          // A floating menu's ground and its hovered row (ODS v2 backgrounds/overlay).
          menu: 'var(--color-bg-menu)',
          'menu-hover': 'var(--color-bg-menu-hover)',

          // Borders
          border: {
            DEFAULT: 'var(--color-border-default)',
            hover: 'var(--color-border-hover)',
            active: 'var(--color-border-active)',
            focus: 'var(--color-border-focus)',
            // The three-column shell's sidebar dividers (ODS v2 borders/subtle).
            panel: 'var(--color-border-panel)',
          },

          // Text
          text: {
            primary: 'var(--color-text-primary)',
            secondary: 'var(--color-text-secondary)',
            tertiary: 'var(--color-text-tertiary)',
            muted: 'var(--color-text-muted)',
            subtle: 'var(--color-text-subtle)',
            disabled: 'var(--color-text-disabled)',
            'on-accent': 'var(--color-text-on-accent)',
            'on-dark': 'var(--color-text-on-dark)',
            // Icons and category labels on the shell's panels (ODS v2 system greys/grey).
            'panel-secondary': 'var(--color-text-panel-secondary)',
          },

          // Accent
          accent: {
            DEFAULT: 'var(--color-accent-primary)',
            hover: 'var(--color-accent-hover)',
            active: 'var(--color-accent-active)',
            secondary: 'var(--color-accent-secondary)',
            'secondary-hover': 'var(--color-accent-secondary-hover)',
            'secondary-active': 'var(--color-accent-secondary-active)',
            focus: 'var(--color-accent-focus)',
            disabled: 'var(--color-accent-disabled)',
            // The active entry's ground in the shell's sidebars (ODS v2 open colors/yellow sec).
            tint: 'var(--color-accent-tint)',
            'tint-hover': 'var(--color-accent-tint-hover)',
            'tint-active': 'var(--color-accent-tint-active)',
          },

          // Status
          success: {
            DEFAULT: 'var(--color-success)',
            hover: 'var(--color-success-hover)',
            active: 'var(--color-success-active)',
            secondary: 'var(--color-success-secondary)',
            'secondary-hover': 'var(--color-success-secondary-hover)',
            'secondary-active': 'var(--color-success-secondary-active)',
          },
          error: {
            DEFAULT: 'var(--color-error)',
            hover: 'var(--color-error-hover)',
            active: 'var(--color-error-active)',
            secondary: 'var(--color-error-secondary)',
            'secondary-hover': 'var(--color-error-secondary-hover)',
            'secondary-active': 'var(--color-error-secondary-active)',
          },
          warning: {
            DEFAULT: 'var(--color-warning)',
            hover: 'var(--color-warning-hover)',
            active: 'var(--color-warning-active)',
            secondary: 'var(--color-warning-secondary)',
            'secondary-hover': 'var(--color-warning-secondary-hover)',
            'secondary-active': 'var(--color-warning-secondary-active)',
            // The three-column shell's warning tag (ODS v2 warning sec / border / text).
            tint: 'var(--color-warning-tint)',
            'tint-border': 'var(--color-warning-tint-border)',
            'tint-text': 'var(--color-warning-tint-text)',
          },
          info: {
            DEFAULT: 'var(--color-info)',
            hover: 'var(--color-info-hover)',
            active: 'var(--color-info-active)',
          },

          // Interactive states
          disabled: 'var(--color-disabled)',
          focus: 'var(--color-focus-ring)',
          'focus-visible': 'var(--color-focus-visible)',

          // Links
          link: {
            DEFAULT: 'var(--color-link)',
            hover: 'var(--color-link-hover)',
            visited: 'var(--color-link-visited)',
          },

          // Brand colors (theme-independent)
          flamingo: {
            pink: {
              DEFAULT: 'var(--ods-flamingo-pink-base)',
              hover: 'var(--ods-flamingo-pink-hover)',
              secondary: 'var(--ods-flamingo-pink-secondary)',
              'secondary-hover': 'var(--ods-flamingo-pink-secondary-hover)',
              'secondary-active': 'var(--ods-flamingo-pink-secondary-action)',
            },
            cyan: {
              DEFAULT: 'var(--ods-flamingo-cyan-base)',
              hover: 'var(--ods-flamingo-cyan-hover)',
              secondary: 'var(--ods-flamingo-cyan-secondary)',
              'secondary-hover': 'var(--ods-flamingo-cyan-secondary-hover)',
              'secondary-active': 'var(--ods-flamingo-cyan-secondary-action)',
            },
            orange: {
              DEFAULT: 'var(--ods-flamingo-orange-base)',
              hover: 'var(--ods-flamingo-orange-hover)',
              secondary: 'var(--ods-flamingo-orange-secondary)',
              'secondary-hover': 'var(--ods-flamingo-orange-secondary-hover)',
              'secondary-active': 'var(--ods-flamingo-orange-secondary-action)',
            },
            violet: {
              DEFAULT: 'var(--ods-flamingo-violet-base)',
              hover: 'var(--ods-flamingo-violet-hover)',
              secondary: 'var(--ods-flamingo-violet-secondary)',
              'secondary-hover': 'var(--ods-flamingo-violet-secondary-hover)',
              'secondary-active': 'var(--ods-flamingo-violet-secondary-action)',
            },
          },
          'open-yellow': {
            DEFAULT: 'var(--ods-open-yellow-base)',
            hover: 'var(--ods-open-yellow-hover)',
            action: 'var(--ods-open-yellow-action)',
            secondary: 'var(--ods-open-yellow-secondary)',
            'secondary-hover': 'var(--ods-open-yellow-secondary-hover)',
            'secondary-action': 'var(--ods-open-yellow-secondary-action)',
            light: 'var(--ods-open-yellow-light)',
            'light-hover': 'var(--ods-open-yellow-light-hover)',
            'light-action': 'var(--ods-open-yellow-light-action)',
          },

          // Attention tokens (ods-colors.css). Components reference these BY
          // NAME (error-state.tsx: `border-ods-attention-red-error` etc.) —
          // without these mappings Tailwind silently generates NOTHING for
          // the class and the component renders colorless in every consumer.
          attention: {
            'red-error': 'var(--ods-attention-red-error)',
            'red-error-hover': 'var(--ods-attention-red-error-hover)',
            'red-error-action': 'var(--ods-attention-red-error-action)',
            'red-error-secondary': 'var(--ods-attention-red-error-secondary)',
            'red-error-secondary-hover': 'var(--ods-attention-red-error-secondary-hover)',
            'red-error-secondary-action': 'var(--ods-attention-red-error-secondary-action)',
            'yellow-warning': 'var(--ods-attention-yellow-warning)',
            'yellow-warning-hover': 'var(--ods-attention-yellow-warning-hover)',
            'yellow-warning-action': 'var(--ods-attention-yellow-warning-action)',
            'yellow-warning-secondary': 'var(--ods-attention-yellow-warning-secondary)',
            'yellow-warning-secondary-hover': 'var(--ods-attention-yellow-warning-secondary-hover)',
            'yellow-warning-secondary-action': 'var(--ods-attention-yellow-warning-secondary-action)',
            'green-success': 'var(--ods-attention-green-success)',
            'green-success-hover': 'var(--ods-attention-green-success-hover)',
            'green-success-action': 'var(--ods-attention-green-success-action)',
            'green-success-secondary': 'var(--ods-attention-green-success-secondary)',
            'green-success-secondary-hover': 'var(--ods-attention-green-success-secondary-hover)',
            'green-success-secondary-action': 'var(--ods-attention-green-success-secondary-action)',
          },

          // Adaptive platform color
          current: 'var(--ods-current)',
        }),
      },
      textColor: {
        ods: withAlphaSupport(
          asText({
            accent: {
              DEFAULT: 'var(--color-accent-primary)',
              hover: 'var(--color-accent-hover)',
              active: 'var(--color-accent-active)',
            },
            link: { DEFAULT: 'var(--color-link)', hover: 'var(--color-link-hover)' },
            warning: {
              DEFAULT: 'var(--color-warning)',
              hover: 'var(--color-warning-hover)',
              active: 'var(--color-warning-active)',
            },
            'open-yellow': { DEFAULT: 'var(--ods-open-yellow-base)', hover: 'var(--ods-open-yellow-hover)' },
            current: 'var(--ods-current)',
          }),
        ),
      },
      // Aligned with the ODS responsive tokens from Figma: md tablet, lg desktop.
      screens: Object.fromEntries(CONTENT_STEPS.map(({ name, viewport }) => [name, `${viewport}px`])),

      borderRadius: {
        lg: 'var(--radius)', // 8px
        md: 'calc(var(--radius) - 2px)', // 6px
        sm: 'calc(var(--radius) - 4px)', // 4px
        xs: 'calc(var(--radius) - 6px)', // 2px
      },

      maxWidth: {
        'ods-content-narrow': '600px',
      },

      fontFamily: {
        sans: ['var(--font-family-body)'],
        mono: ['var(--font-family-mono)'],
        body: ['var(--font-family-body)'],
        heading: ['var(--font-family-heading)'],
      },

      // =================================================
      // TYPOGRAPHY
      // =================================================
      fontSize: {
        // Responsive heading sizes (from ods-responsive-tokens.css)
        'heading-1': ['var(--font-size-h1-title)', { lineHeight: 'var(--font-line-space-h1-main-title)' }],
        'heading-2': ['var(--font-size-h2-sub-title)', { lineHeight: 'var(--font-line-space-h2-sub-title)' }],
        'heading-3': ['var(--font-size-h3-body)', { lineHeight: 'var(--font-line-space-h3-body)' }],
        'heading-4': ['var(--font-size-h4-body)', { lineHeight: 'var(--font-line-space-h4-body)' }],
        'heading-5': ['var(--font-size-h5-caption)', { lineHeight: 'var(--font-line-space-h5-caption)' }],
        'heading-6': ['var(--font-size-h6-caption)', { lineHeight: 'var(--font-line-space-h6-caption)' }],
      },

      // =================================================
      // SHADOWS
      // =================================================
      boxShadow: {
        card: 'var(--shadow-card)',
        'card-hover': 'var(--shadow-card-hover)',
        modal: 'var(--shadow-modal)',
        dropdown: 'var(--shadow-dropdown)',
        tooltip: 'var(--shadow-tooltip)',
        focus: 'var(--shadow-focus)',
        accent: 'var(--shadow-accent)',
        'accent-lg': 'var(--shadow-accent-lg)',
      },

      // =================================================
      // TRANSITIONS
      // =================================================
      transitionDuration: {
        fast: 'var(--duration-fast)',
        normal: 'var(--duration-normal)',
        slow: 'var(--duration-slow)',
        slower: 'var(--duration-slower)',
      },
      transitionTimingFunction: {
        bounce: 'var(--ease-bounce)',
        elastic: 'var(--ease-elastic)',
      },

      // =================================================
      // Z-INDEX
      // =================================================
      zIndex: {
        dropdown: 'var(--z-dropdown)',
        sticky: 'var(--z-sticky)',
        fixed: 'var(--z-fixed)',
        'modal-backdrop': 'var(--z-modal-backdrop)',
        modal: 'var(--z-modal)',
        popover: 'var(--z-popover)',
        tooltip: 'var(--z-tooltip)',
        notification: 'var(--z-notification)',
        debug: 'var(--z-debug)',
      },

      // =================================================
      // ANIMATIONS
      // =================================================
      keyframes: {
        'accordion-down': {
          from: { height: '0' },
          to: { height: 'var(--radix-accordion-content-height)' },
        },
        'accordion-up': {
          from: { height: 'var(--radix-accordion-content-height)' },
          to: { height: '0' },
        },
        'fade-in': {
          from: { opacity: '0' },
          to: { opacity: '1' },
        },
        // Chat streaming affordances. Defined here, not in an inline <style>
        // the component renders: those tags were rewritten on every render,
        // i.e. every streamed chunk, and each rewrite made WebKit restyle and
        // relayout the whole document.
        'cursor-blink': {
          '50%': { opacity: '0' },
        },
        'dot-pulse': {
          '0%, 80%, 100%': { transform: 'scale(1)', opacity: '0.7' },
          '40%': { transform: 'scale(1.5)', opacity: '1' },
        },
        // The dot on a LIVE tag: opacity only, so it reads as "on air" without moving.
        'live-pulse': {
          '0%, 100%': { opacity: '1' },
          '50%': { opacity: '0.25' },
        },
        // The time a self-playing list gives its open row, as a line that fills (its duration is set by the caller).
        'fill-x': {
          from: { transform: 'scaleX(0)' },
          to: { transform: 'scaleX(1)' },
        },
        // A deck's front card goes to the back: it drops away over the others, then stands in its slot behind them
        // (`--deck-slot`, its resting transform).
        'deck-leave': {
          '0%': {
            transform: 'none',
            opacity: '1',
            zIndex: '40',
            animationTimingFunction: 'cubic-bezier(0.3, 0, 0.8, 0.15)',
          },
          '24%': { transform: 'translateY(16px)', opacity: '0', zIndex: '40' },
          '25%': { transform: 'var(--deck-slot)', opacity: '0', zIndex: '0' },
          '100%': { transform: 'var(--deck-slot)', opacity: '1', zIndex: '0' },
        },
      },
      animation: {
        'accordion-down': 'accordion-down 0.2s ease-out',
        'accordion-up': 'accordion-up 0.2s ease-out',
        'fade-in': 'fade-in 0.3s ease-out',
        'cursor-blink': 'cursor-blink 1s steps(1) infinite',
        'dot-pulse': 'dot-pulse 1.4s ease-in-out infinite',
        'live-pulse': 'live-pulse 1.6s ease-in-out infinite',
        'fill-x': 'fill-x linear both',
        'deck-leave': 'deck-leave 0.5s linear',
      },
    },
  },
  plugins: [
    tailwindcssAnimate,
    odsTypographyPlugin,
    odsContentAreaPlugin,
    odsDragAndDropPlugin,
    odsSkeletonPlugin,
    containerQueries,
  ],
};

export default config;
