'use client';

import { createContext, useCallback, useContext, useEffect, useMemo, type CSSProperties, type ReactNode } from 'react';
import {
  AGENT_IDENTITIES_API_PATH,
  useAgentIdentities,
  type AgentIdentityIcon,
  type AgentIdentityIcons,
} from '../hooks/use-agent-identities';
import { identityTint } from '../utils/identity-tint';
import { HEX_PATTERN } from '../utils/ods-color-utils';
import { TextLineSkeleton } from './loading/unified-skeleton';

/**
 * The colour an agent's GLYPH is drawn in when its identity names none: the
 * theme's text colour, the same wherever the mark sits. An agent's mark is one
 * picture everywhere, never tinted by the surface around it (a status-coloured
 * tile, a muted button). An identity's own `props.color` wins.
 */
export const AGENT_GLYPH_COLOR = 'var(--color-text-primary)';

/**
 * How an agent's PICTURE is drawn, everywhere: cropped to a circle, filling its
 * box. The picture an identity stores is a plain square; the circle is made here,
 * by the page, never baked into the file.
 */
export const AGENT_PICTURE_CLASS = 'rounded-full object-cover';

/** `null` with no provider above: nothing was asked to supply the identities. */
const AgentIdentityContext = createContext<ReadonlyMap<string, AgentIdentityIcon> | null>(null);

function Provide({ icons, children }: { icons: AgentIdentityIcons | undefined; children: ReactNode }) {
  const bySlug = useMemo(() => {
    const map = new Map<string, AgentIdentityIcon>();
    for (const [slug, icon] of Object.entries(icons ?? {})) if (icon) map.set(slug, icon);
    return map;
  }, [icons]);
  return <AgentIdentityContext.Provider value={bySlug}>{children}</AgentIdentityContext.Provider>;
}

/** The identities read from the server (`useAgentIdentities`); it needs the host's react-query client. */
function ProvideFromServer({
  endpoint,
  enabled,
  children,
}: {
  endpoint: string;
  enabled: boolean;
  children: ReactNode;
}) {
  return <Provide icons={useAgentIdentities(endpoint, enabled)}>{children}</Provide>;
}

/**
 * The AI agents' identity icons, by agent slug.
 *
 * An agent's picture is a record the product keeps (its agent identity: its
 * name and icon). Mounted once, this provider makes every mark of an agent,
 * wherever a component of this library or of the host draws one (`AgentMark`,
 * `EntityIcon`), the icon its identity holds. A change to the identity reaches
 * every mark with no edit to a call site.
 *
 * Where the identities come from:
 *   - `icons`: the host's own copy (one it read on the server). No request.
 *   - no `icons`: read FROM THE SERVER by `useAgentIdentities` (`endpoint`,
 *     default `AGENT_IDENTITIES_API_PATH`; an embedder passes its proxy path).
 *
 * The library packages no picture of an agent. Until the answer lands and while
 * it cannot be read a mark's box is empty; a read lost to a failure that can
 * pass is asked again with no remount (`useAgentIdentities` has the rule).
 * With no provider at all that is a mistake of the host, said once in the
 * console outside production.
 */
export function AgentIdentityProvider({
  icons,
  endpoint = AGENT_IDENTITIES_API_PATH,
  enabled = true,
  children,
}: {
  /** The host's copy of each agent's identity icon. Omit it and the provider reads them from `endpoint`. */
  icons?: AgentIdentityIcons;
  /** GET endpoint for the identities, used when `icons` is not given. */
  endpoint?: string;
  /**
   * Whether the identities may be read yet. A host that signs its requests passes
   * "the session is in place": until then no read is sent and every mark keeps its
   * empty box. Default true (a public site, or a host whose proxy signs for it).
   */
  enabled?: boolean;
  children: ReactNode;
}) {
  if (icons) return <Provide icons={icons}>{children}</Provide>;
  return (
    <ProvideFromServer endpoint={endpoint} enabled={enabled}>
      {children}
    </ProvideFromServer>
  );
}

/** The icon the identity of the agent with this slug holds; undefined when none is known. */
export function useAgentIdentityIcon(slug: string | null | undefined): AgentIdentityIcon | undefined {
  const identities = useContext(AgentIdentityContext);
  const unprovided = !identities && Boolean(slug);
  useEffect(() => {
    if (!unprovided || process.env.NODE_ENV === 'production') return;
    console.error(
      `[AgentIdentity] the mark of "${slug}" was asked for with no <AgentIdentityProvider> above it: ` +
        'agents are drawn from their server identities only, so mount the provider once at the root.',
    );
  }, [unprovided, slug]);
  return identities?.get(slug ?? '');
}

/**
 * The name the identity of the agent with this slug holds ("Mingo AI"): THE way a component names an agent, never a
 * name typed beside it. Undefined until the identities are read (draw the name's skeleton) or when none is known.
 */
export function useAgentIdentityName(slug: string | null | undefined): string | undefined {
  return useAgentIdentityIcon(slug)?.agentName ?? undefined;
}

/**
 * Each agent identity's accent, as a lookup by slug: the hex colour its
 * identity stores, or undefined when it names none (the caller then draws the platform's
 * accent). THE way anything is drawn in an agent's colour: never a colour
 * chosen per agent in a component. A lookup, not one value, because a row of
 * agents (a tab per agent) needs every one of them.
 */
export function useAgentAccents(): (slug: string | null | undefined) => string | undefined {
  const identities = useContext(AgentIdentityContext);
  return useCallback(
    slug => {
      const accent = identities?.get(slug ?? '')?.accent;
      return typeof accent === 'string' && HEX_PATTERN.test(accent) ? accent : undefined;
    },
    [identities],
  );
}

/**
 * The tint of a surface that belongs to an agent (a card of its answer, the
 * window it works in), from the agent's own identity colour. THE way a surface
 * is tinted for an agent: a component names the agent, never a colour. With no
 * agent, or one whose identity names no colour, there is no tint.
 */
export function useAgentTint(slug: string | null | undefined): CSSProperties | undefined {
  return identityTint(useAgentAccents()(slug));
}

/**
 * An agent's name in running text: the name its identity holds (`useAgentIdentityName`), or its line's skeleton until
 * the identities are read. THE way a sentence names an agent, so a renamed identity renames every sentence.
 */
export function AgentNameText({ agent }: { agent: string }) {
  const name = useAgentIdentityName(agent);
  return name ? <>{name}</> : <TextLineSkeleton type="h6" as="span" className="inline-block w-12 align-middle" />;
}
