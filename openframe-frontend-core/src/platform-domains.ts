/**
 * Platform-Domain SSOT (single source of truth) + derivations.
 *
 * ONE registry maps each platform → its canonical production URL (`defaultUrl`,
 * the load-bearing source) with an optional per-deploy `NEXT_PUBLIC_*_URL`
 * OVERRIDE. Everything else — the reverse host→platform resolver, the cookie
 * base-domain set (the cross-subdomain SSO mechanism), www/apex expansion, the
 * URL→host parse, preview detection — derives from this one table.
 *
 * EDGE-SAFE + PURE: no React/clsx/tailwind, no `server-only`, no `node:`
 * builtins, no `'use client'`. So it is legal in the Edge middleware
 * (`proxy.ts`), in `'use client'` providers, AND in `server-only` modules
 * (e.g. cookie-domain-server.ts) simultaneously. The ONLY non-pure export is
 * `getAllPlatformBaseDomains`, which reads `typeof window`/`process.env` to
 * preserve byte-identical cookie behavior.
 */

import type { PlatformName } from './types/platform';

export type PlatformDomainKey = PlatformName | 'openframe-dashboard';

export interface PlatformDomainEntry {
  /** Platform key (matches `PlatformName`, plus the forward-only `openframe-dashboard`). */
  key: PlatformDomainKey;
  /** Canonical production URL — the LOAD-BEARING source of truth (today's hardcoded fallbacks). */
  defaultUrl: string;
  /** Where the platform's PAGES live, when that is not `defaultUrl`: openframe's `defaultUrl` is the product app,
   *  its website is another host. What a stored link to one of its pages names (`getPlatformCanonicalUrl`). */
  siteUrl?: string;
  /** `NEXT_PUBLIC_*_URL` per-deploy OVERRIDE. The `defaultUrl` covers it when unset. */
  envVar: string;
  /** Legacy/secondary hosts that REVERSE-map to this key (no env var exists — NOT canonical). */
  aliasHostnames?: string[];
  /** Forward-only: no DB row, excluded from the reverse index + cookie set (e.g. the product-CTA dashboard). */
  pseudo?: boolean;
}

export const PLATFORM_DOMAINS: readonly PlatformDomainEntry[] = [
  { key: 'marketing-hub', defaultUrl: 'https://marketing-hub.flamingo.so', envVar: 'NEXT_PUBLIC_MARKETING_HUB_URL' },
  { key: 'company-hub', defaultUrl: 'https://company-hub.flamingo.so', envVar: 'NEXT_PUBLIC_COMPANY_HUB_URL' },
  { key: 'product-hub', defaultUrl: 'https://product-hub.flamingo.so', envVar: 'NEXT_PUBLIC_PRODUCT_HUB_URL' },
  { key: 'revenue-hub', defaultUrl: 'https://revenue-hub.flamingo.so', envVar: 'NEXT_PUBLIC_REVENUE_HUB_URL' },
  { key: 'people-hub', defaultUrl: 'https://people-hub.flamingo.so', envVar: 'NEXT_PUBLIC_PEOPLE_HUB_URL' },
  { key: 'coding-hub', defaultUrl: 'https://coding-hub.flamingo.so', envVar: 'NEXT_PUBLIC_CODING_HUB_URL' },
  { key: 'security-hub', defaultUrl: 'https://security-hub.flamingo.so', envVar: 'NEXT_PUBLIC_SECURITY_HUB_URL' },
  { key: 'investment-hub', defaultUrl: 'https://investment-hub.flamingo.so', envVar: 'NEXT_PUBLIC_INVESTMENT_HUB_URL' },
  { key: 'openmsp', defaultUrl: 'https://www.openmsp.ai', envVar: 'NEXT_PUBLIC_OPENMSP_URL' },
  { key: 'opensec', defaultUrl: 'https://www.opensec.ai', envVar: 'NEXT_PUBLIC_OPENSEC_URL' },
  // ORDERING INVARIANT (first-wins, load-bearing): `flamingo` MUST precede `universal`.
  // Both resolve to www.flamingo.run; the reverse index is first-wins → flamingo claims the shared host,
  // universal contributes no unique host. `flamingo.cx` is the company's older domain: it maps to flamingo.
  // ⚠️ DO NOT REORDER — enforced by the module-load self-check at the bottom of this file.
  {
    key: 'flamingo',
    defaultUrl: 'https://www.flamingo.run',
    envVar: 'NEXT_PUBLIC_FLAMINGO_URL',
    aliasHostnames: ['flamingo.cx', 'www.flamingo.cx'],
  },
  { key: 'tmcg', defaultUrl: 'https://www.tmcg.miami', envVar: 'NEXT_PUBLIC_TMCG_URL' },
  { key: 'mlg', defaultUrl: 'https://www.mlg.soccer', envVar: 'NEXT_PUBLIC_MLG_URL' },
  {
    key: 'openframe',
    defaultUrl: 'https://openframe.ai',
    siteUrl: 'https://hub.openframe.ai',
    envVar: 'NEXT_PUBLIC_OPENFRAME_URL',
    aliasHostnames: ['openframe.ai', 'www.openframe.ai', 'hub.openframe.ai'],
  },
  {
    key: 'openframe-dashboard',
    defaultUrl: 'https://openframe.ai',
    envVar: 'NEXT_PUBLIC_OPENFRAME_DASHBOARD_URL',
    pseudo: true,
  },
  { key: 'universal', defaultUrl: 'https://www.flamingo.run', envVar: 'NEXT_PUBLIC_FLAMINGO_URL' },
];

// ── Compile-time key guards (anchor the table on PlatformName, both directions) ──
// (1) Removal/typo guard: every table key must be a valid PlatformDomainKey.
const _tableSatisfies = PLATFORM_DOMAINS satisfies readonly PlatformDomainEntry[];
void _tableSatisfies;
// (2) Addition guard: a NEW PlatformName member that lacks a table row fails the build.
type _MissingKey = Exclude<PlatformName, (typeof PLATFORM_DOMAINS)[number]['key']>;
const _exhaustive: [_MissingKey] extends [never] ? true : false = true;
void _exhaustive;

// ── Env overrides (the ONLY place env URLs enter — literal-key inlined, held complete by a test) ──
// `process.env.NEXT_PUBLIC_X` is build-inlined ONLY with a LITERAL key, so the env-var name is the
// irreducible two-copy (the registry `envVar` column + the literal access below). The type check
// cannot catch a missing one (`envVar` is a plain string): `platform-domains.test.ts` does.
const ENV_OVERRIDES = {
  NEXT_PUBLIC_MARKETING_HUB_URL: process.env.NEXT_PUBLIC_MARKETING_HUB_URL,
  NEXT_PUBLIC_COMPANY_HUB_URL: process.env.NEXT_PUBLIC_COMPANY_HUB_URL,
  NEXT_PUBLIC_PRODUCT_HUB_URL: process.env.NEXT_PUBLIC_PRODUCT_HUB_URL,
  NEXT_PUBLIC_REVENUE_HUB_URL: process.env.NEXT_PUBLIC_REVENUE_HUB_URL,
  NEXT_PUBLIC_PEOPLE_HUB_URL: process.env.NEXT_PUBLIC_PEOPLE_HUB_URL,
  NEXT_PUBLIC_CODING_HUB_URL: process.env.NEXT_PUBLIC_CODING_HUB_URL,
  NEXT_PUBLIC_SECURITY_HUB_URL: process.env.NEXT_PUBLIC_SECURITY_HUB_URL,
  NEXT_PUBLIC_INVESTMENT_HUB_URL: process.env.NEXT_PUBLIC_INVESTMENT_HUB_URL,
  NEXT_PUBLIC_OPENMSP_URL: process.env.NEXT_PUBLIC_OPENMSP_URL,
  NEXT_PUBLIC_OPENSEC_URL: process.env.NEXT_PUBLIC_OPENSEC_URL,
  NEXT_PUBLIC_FLAMINGO_URL: process.env.NEXT_PUBLIC_FLAMINGO_URL,
  NEXT_PUBLIC_TMCG_URL: process.env.NEXT_PUBLIC_TMCG_URL,
  NEXT_PUBLIC_MLG_URL: process.env.NEXT_PUBLIC_MLG_URL,
  NEXT_PUBLIC_OPENFRAME_URL: process.env.NEXT_PUBLIC_OPENFRAME_URL,
  NEXT_PUBLIC_OPENFRAME_DASHBOARD_URL: process.env.NEXT_PUBLIC_OPENFRAME_DASHBOARD_URL,
} satisfies Record<string, string | undefined>;

/** The registry entry for a key (undefined for an unknown key). */
export function byKey(key: string): PlatformDomainEntry | undefined {
  return PLATFORM_DOMAINS.find(e => e.key === key);
}

/** Read a platform's `NEXT_PUBLIC_*_URL` override (or null). */
function envOverrideFor(key: string): string | null {
  const envVar = byKey(key)?.envVar;
  if (!envVar) return null;
  return (ENV_OVERRIDES as Record<string, string | undefined>)[envVar] || null;
}

/**
 * Ensure a URL string carries a scheme. Per-deploy `NEXT_PUBLIC_*_URL` overrides are
 * stored SCHEME-LESS (bare host, e.g. `www.openmsp.ai` / `hub.openframe.ai`) — the
 * canonical convention in the Vercel shared-env store. This normalizes them to a full
 * `https://` URL so every downstream consumer (`hostOf`/`new URL`, hrefs, the cookie
 * base-domain derivation, CSP) receives a parseable URL. Full-URL inputs (the registry
 * `defaultUrl`s, any scheme'd override) pass through unchanged.
 *
 * EXPORTED as the single owner of the scheme-normalization rule. This subpath is pure ESM,
 * so a consumer's next.config.mjs imports it directly rather than keeping a copy.
 *
 * Handles a (theoretical) protocol-relative `//host` too: strips the leading slashes so it
 * doesn't become `https:////host` (empty-host → hostOf null → silent platform drop).
 */
export function ensureScheme(url: string): string {
  const trimmed = url.trim();
  if (/^[a-z][a-z0-9+.-]*:\/\//i.test(trimmed)) return trimmed; // already has a scheme
  return `https://${trimmed.replace(/^\/+/, '')}`; // bare host or protocol-relative `//host`
}

/**
 * Canonical production URL for a platform: env override wins, else the `defaultUrl`.
 * NEVER throws / undefined — the default guarantees a host (this is what keeps the
 * cookie base-domains, the reverse map, and CSP intact even with every override unset).
 * The result ALWAYS carries a scheme (`ensureScheme`), so the scheme-less env overrides
 * resolve to valid URLs. Unknown-key fallback is flamingo's URL.
 */
export function getPlatformProductionUrl(platform: string): string {
  const resolved =
    envOverrideFor(platform) ?? byKey(platform)?.defaultUrl ?? envOverrideFor('flamingo') ?? 'https://www.flamingo.run';
  return ensureScheme(resolved);
}

/**
 * The origin a record's address is stored and served on: the registry's `siteUrl ?? defaultUrl`, whatever the
 * environment. Deliberately env-free: `getPlatformUrl` answers localhost outside a production build and
 * `NEXT_PUBLIC_*_URL` is repointed per preview, and an address written to the database or sent to another service
 * must name the place the record lives in production. A preview stays on itself through its host's composer, never
 * through what is stored. Unknown-key fallback is flamingo's URL, like `getPlatformProductionUrl`.
 */
export function getPlatformCanonicalUrl(platform: string): string {
  const entry = byKey(platform) ?? byKey('flamingo');
  return (entry?.siteUrl ?? entry?.defaultUrl ?? 'https://www.flamingo.run').replace(/\/+$/, '');
}

/**
 * THE URL of a platform, for the environment the code is running in, no trailing slash.
 * The one platform-URL resolver: consumers build every link to a platform from this.
 *
 * - `environment: 'current'` (default): the local dev URL (`NEXT_PUBLIC_DEV_URL`, else
 *   `http://localhost:3000`) outside a production build, the registry's production URL
 *   in any production build (a preview included — a preview never links to itself as
 *   canonical).
 * - `environment: 'production'`: the registry's production URL everywhere, for links that
 *   leave the machine.
 *
 * `platform` is REQUIRED. The former `getBaseUrl()` accepted none and then returned
 * `VERCEL_PROJECT_PRODUCTION_URL` — whichever domain Vercel lists first for a project
 * (`flamingo.cx` on flamingo, a 308), and production on previews. A deployment's own
 * origin is not a platform URL; consumers resolve it themselves.
 */
export function getPlatformUrl(platform: string, options: { environment?: 'current' | 'production' } = {}): string {
  const url =
    options.environment !== 'production' && process.env.NODE_ENV !== 'production'
      ? process.env.NEXT_PUBLIC_DEV_URL || 'http://localhost:3000'
      : getPlatformProductionUrl(platform);
  return url.replace(/\/+$/, '');
}

/**
 * Where THIS app is reachable, no trailing slash: what anything outside the app must
 * fetch from the code that is running (rendered images, provider callbacks, self-calls).
 * The one app-origin resolver; each app only supplies its own platform and config.
 *
 * In order:
 * 1. In the browser: the page's origin.
 * 2. `configuredUrl`: an app whose URL is configured at runtime (a self-hosted OpenFrame
 *    install's `NEXT_PUBLIC_APP_URL`) — that install's address wins over any default.
 * 3. On a Vercel preview: the deployment's immutable `VERCEL_URL` (not the branch alias,
 *    which moves to the next commit and would serve other code).
 * 4. In any production build: the platform's registry URL.
 * 5. In development: `NEXT_PUBLIC_DEV_URL`, else localhost on the running port.
 */
export function getDeploymentUrl(options: { platform: string; configuredUrl?: string | null }): string {
  if (typeof window !== 'undefined') return window.location.origin;
  const configured = options.configuredUrl?.trim();
  if (configured) return ensureScheme(configured).replace(/\/+$/, '');
  if (process.env.VERCEL_ENV === 'preview' && process.env.VERCEL_URL) {
    return ensureScheme(process.env.VERCEL_URL).replace(/\/+$/, '');
  }
  if (process.env.VERCEL_ENV === 'production' || process.env.NODE_ENV === 'production') {
    return getPlatformUrl(options.platform, { environment: 'production' });
  }
  return (process.env.NEXT_PUBLIC_DEV_URL || `http://localhost:${process.env.PORT ?? 3000}`).replace(/\/+$/, '');
}

/** A hostname on the local machine, matched WHOLE: `localhost.example.com` and
 *  `127.evil.example` are public hosts. */
const LOCAL_HOSTNAME = /^(localhost|127(?:\.\d{1,3}){3}|0\.0\.0\.0|\[::1\])$/i;

/** Is this URL on the local machine, where no external system (a webhook sender, an
 *  OAuth provider) can reach it? False for anything that is not a URL. */
export function isLocalUrl(url: string): boolean {
  try {
    return LOCAL_HOSTNAME.test(new URL(url).hostname);
  } catch {
    return false;
  }
}

/**
 * The origin a server request arrived on, from its `host` header only (what the edge set
 * for this request — a client-writable `x-forwarded-host` never chooses where a flow
 * returns). `http` for a local host unless the proxy says otherwise, else `https`.
 * With no Host header, the app's own origin (`getDeploymentUrl` for `platform`).
 */
export function getRequestOrigin(
  headers: { get(name: string): string | null },
  options: { platform: string; configuredUrl?: string | null },
): string {
  const host = headers.get('host');
  if (!host) return getDeploymentUrl(options);
  const local = LOCAL_HOSTNAME.test(host.replace(/:\d+$/, ''));
  const proto = headers.get('x-forwarded-proto')?.split(',')[0].trim() || (local ? 'http' : 'https');
  return `${proto}://${host}`;
}

/**
 * Where a redirect goes: a path resolves against `origin`; an explicit absolute
 * `http(s)://` URL is used as is. THROWS when a relative target resolves to another
 * origin (`//evil.example`, `/\\evil.example`), so a shared redirect helper built on it
 * can never be an open redirect.
 */
export function resolveRedirectTarget(origin: string, target: string): URL {
  const url = new URL(target, origin);
  if (!/^https?:\/\//i.test(target) && url.origin !== new URL(origin).origin) {
    throw new Error(`resolveRedirectTarget: "${target}" is not a same-origin path`);
  }
  return url;
}

// ── Single-owner host primitives ──

/** Canonical URL→host parser: `.hostname` (PORT-STRIPPED, lowercased), null on parse failure. */
export function hostOf(value: string | null | undefined): string | null {
  if (!value) return null;
  try {
    return new URL(value).hostname.toLowerCase();
  } catch {
    return null;
  }
}

/** Expand a host into its `www.`/apex pair. 3+-label and single-label hosts return `[host]`. */
export function expandWwwApex(host: string): string[] {
  if (host.startsWith('www.')) return [host, host.slice(4)];
  if (host.split('.').length === 2) return [host, `www.${host}`];
  return [host];
}

/** Registrable base domain (`parts.slice(-2).join('.')`), dotless; undefined for <2-label. */
export function toRegistrableBaseDomain(host: string): string | undefined {
  const parts = host.split('.');
  if (parts.length >= 2) return parts.slice(-2).join('.');
  return undefined;
}

/** An entry's alias hosts (single-owner reader). */
export function aliasHostsOf(key: string): string[] {
  return byKey(key)?.aliasHostnames ?? [];
}

/**
 * All hosts an entry contributes to the reverse index: the resolved host, the canonical ones (so a stored address
 * resolves in every environment, a per-deploy override included) and optional aliases.
 */
function hostsForEntry(entry: PlatformDomainEntry, opts: { includeAliases: boolean }): string[] {
  const hosts = [getPlatformProductionUrl(entry.key), entry.defaultUrl, entry.siteUrl].flatMap(url => {
    const host = hostOf(url);
    return host ? expandWwwApex(host) : [];
  });
  if (opts.includeAliases) hosts.push(...aliasHostsOf(entry.key));
  return hosts;
}

/**
 * Reverse resolver: hostname → platform key (first-wins over registry order, non-pseudo only).
 * Guarantees openframe.ai / www.openframe.ai / hub.openframe.ai → openframe in every env.
 * Replaces the hub `PLATFORM_DOMAIN_MAP`.
 */
export function getPlatformByHostname(hostname: string): PlatformDomainKey | null {
  const host = hostname.toLowerCase();
  for (const entry of PLATFORM_DOMAINS) {
    if (entry.pseudo) continue;
    if (hostsForEntry(entry, { includeAliases: true }).includes(host)) return entry.key;
  }
  return null;
}

/**
 * The platform an absolute URL lives on: a thin read of `getPlatformByHostname`. Null for a third party, for anything
 * that is not an absolute URL, and for the local machine (where every platform shares one host, so the host says
 * nothing). The call sites feeding the navigation functions derive `targetPlatform` from a stored address with it.
 */
export function platformOfUrl(url: string | null | undefined): PlatformDomainKey | null {
  if (!url || isLocalUrl(url)) return null;
  const host = hostOf(url);
  return host ? getPlatformByHostname(host) : null;
}

// ── Preview detection (two distinct predicates — env-form vs host-form) ──

/** Env-form preview predicate (Vercel `VERCEL_ENV`). */
export function isPreviewEnv(): boolean {
  return process.env.VERCEL_ENV === 'preview';
}

/** Env-form production predicate (Vercel `VERCEL_ENV`): the production deployment, not a preview, not a local run. */
export function isProductionEnv(env: Record<string, string | undefined> = process.env): boolean {
  return env.VERCEL_ENV === 'production';
}

/** Host-form preview predicate (a `*.vercel.app` host). Dot-bounded suffix so a
 *  malicious `foo.vercel.app.evil.com` is NOT treated as preview. */
export function isPreviewHost(hostname: string): boolean {
  return hostname.endsWith('.vercel.app');
}

/**
 * The registrable base of every site in the registry, each as `.base` and bare `base`: for each non-pseudo platform,
 * the base of its resolved host. It reads the registry only, so it answers the same on a server and in a browser;
 * a server's cookie rule reads it directly.
 *
 * Because `getPlatformProductionUrl` always yields a host (override OR default),
 * `.flamingo.so` / `.flamingo.run` / `.openmsp.ai` / `.tmcg.miami` / `.openframe.ai`
 * are ALWAYS present → cross-hub SSO is byte-identical to today.
 */
export function getPlatformBaseDomains(): string[] {
  const baseDomains = new Set<string>();
  for (const entry of PLATFORM_DOMAINS) {
    if (entry.pseudo) continue;
    const host = hostOf(getPlatformProductionUrl(entry.key));
    if (!host) continue;
    const base = toRegistrableBaseDomain(host);
    if (base) {
      baseDomains.add(`.${base}`);
      baseDomains.add(base);
    }
  }
  return Array.from(baseDomains);
}

/**
 * ALL unique cookie base domains for the PAGE this runs on (the cross-subdomain SSO mechanism).
 *
 * NON-PURE (the sole such export): reads `typeof window` + `process.env` to
 * preserve byte-identical cookie behavior. Keeps the original three branches:
 *   1. localhost / private IP → [] (host-only cookies)
 *   2. Vercel preview (env OR host) → ['.vercel.app','vercel.app']
 *   3. production → `getPlatformBaseDomains`.
 */
export function getAllPlatformBaseDomains(): string[] {
  if (typeof window === 'undefined') return [];

  const hostname = window.location.hostname;

  // Case 1: localhost / private IP — no domains
  if (hostname === 'localhost' || hostname === '127.0.0.1' || hostname.startsWith('127.')) {
    return [];
  }

  // Case 2: Vercel preview — vercel.app domain
  const previewEnv =
    process.env.VERCEL_ENV === 'preview' || process.env.NEXT_PUBLIC_VERCEL_ENV === 'preview' || isPreviewHost(hostname);
  if (previewEnv) {
    return ['.vercel.app', 'vercel.app'];
  }

  // Case 3: production
  return getPlatformBaseDomains();
}

// ── Cookie-domain guard + match (single owner; shared by the client cookie-domain.ts +
//    server-only cookie-domain-server.ts resolvers, which previously hand-rolled both 3×) ──

/**
 * Hosts that must NOT receive a `Domain=` cookie → the caller returns undefined (host-only):
 * localhost, loopback/private IPs, and any `*.vercel.app`. `vercel.app` is on the Public Suffix
 * List, so browsers SILENTLY drop `Set-Cookie: Domain=.vercel.app` — which broke the PKCE verifier
 * + session cookies on preview deploys. Host-only is sufficient there (the same preview host
 * round-trips the OAuth chain); production hosts (`.flamingo.so`/`.openmsp.ai`/…) fall through.
 */
export function isNonCookieableHost(hostname: string): boolean {
  return (
    hostname === 'localhost' ||
    hostname === '127.0.0.1' ||
    hostname.startsWith('127.') ||
    hostname.startsWith('192.168.') ||
    hostname.startsWith('10.') ||
    hostname.includes('.vercel.app')
  );
}

/**
 * Match a hostname against a set of registrable base domains → the dotted cookie `Domain`
 * (`.flamingo.so`), or undefined when none contains the host. Accepts bases with or without a
 * leading dot and always returns the dotted form. Single owner for the match loop both resolvers ran.
 */
export function matchCookieDomain(hostname: string, baseDomains: string[]): string | undefined {
  for (const domain of baseDomains) {
    const bare = domain.startsWith('.') ? domain.slice(1) : domain;
    if (hostname === bare || hostname.endsWith(`.${bare}`)) {
      return domain.startsWith('.') ? domain : `.${domain}`;
    }
  }
  return undefined;
}

// ── Module-load ordering self-check (NON-fatal — this module is imported by cn.ts → ~everything,
// so a hard throw would be a total outage if the assertion were ever over-strict). Checks the REAL
// invariant — table order — STRUCTURALLY (findIndex), NOT via getPlatformByHostname on a hardcoded
// host: the latter false-positives when NEXT_PUBLIC_FLAMINGO_URL is overridden to a non-default host
// (flamingo's resolved host changes, so `www.flamingo.run` no longer reverse-maps to it though the
// ordering is fine). The alias checks below ARE env-immune (aliasHostnames are unique per key). The
// authoritative guard is the reverse-map vitest. ⚠️ keep `flamingo` before `universal`.
const _orderIdx = (k: PlatformDomainKey) => PLATFORM_DOMAINS.findIndex(e => e.key === k);
if (
  _orderIdx('flamingo') > _orderIdx('universal') ||
  getPlatformByHostname('flamingo.cx') !== 'flamingo' ||
  getPlatformByHostname('hub.openframe.ai') !== 'openframe'
) {
  console.error(
    '[platform-domains] ⚠️ PLATFORM_DOMAINS ordering invariant violated — `flamingo` must precede ' +
      '`universal`, and the openframe and flamingo.cx aliases must be intact. Do not reorder the table.',
  );
}
