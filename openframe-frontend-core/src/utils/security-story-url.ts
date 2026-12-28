/**
 * The addresses of a security story (design doc #107): urgency in a URL, the list and story paths, and the MCP call
 * that reads a story. Its playbook opens in OpenFrame through `aiPlaybookLink`. The shape is `types/security-story`.
 */

import { SECURITY_STORY_URGENCIES, type SecurityStory, type SecurityStoryUrgency } from '../types/security-story';
import { SECURITY_STORY_STEPS_SECTION_ID } from './security-story-copy';

/** An urgency in a URL (`?urgency=act-today`), as RSS, the API and the list page spell it. */
export const SECURITY_STORY_URGENCY_URL_VALUES: Record<SecurityStoryUrgency, string> = {
  act_today: 'act-today',
  this_week: 'this-week',
  watch: 'keep-an-eye-on',
};
export function securityStoryUrgencyFromUrl(value: string | null | undefined): SecurityStoryUrgency | null {
  if (!value) return null;
  const hit = SECURITY_STORY_URGENCIES.find(u => SECURITY_STORY_URGENCY_URL_VALUES[u] === value || u === value);
  return hit ?? null;
}
/** The list's query parameter that holds an urgency (`?urgency=act-today`). */
export const SECURITY_STORY_URGENCY_PARAM = 'urgency';
/** THE address of a story list at one urgency (a badge's link, a feed's filter): `<basePath>?urgency=<url value>`. */
export function securityStoryUrgencyHref(basePath: string, urgency: SecurityStoryUrgency): string {
  return `${basePath}?${SECURITY_STORY_URGENCY_PARAM}=${SECURITY_STORY_URGENCY_URL_VALUES[urgency]}`;
}
/** Where a story's page lives when the host wires no content link rule (`composeContentUrl`). */
export const SECURITY_STORY_BASE_PATH = '/stories';

/** The last part of a story's "How Mingo fixes it" page, on a site that has it: `<story>/fix`. */
export const SECURITY_STORY_FIX_SEGMENT = 'fix';

/** THE address of a story's "How Mingo fixes it" page, from the address of its page (its query and anchor left out). */
export function securityStoryFixPageHref(storyHref: string): string {
  return `${storyHref.split(/[?#]/, 1)[0]}/${SECURITY_STORY_FIX_SEGMENT}`;
}

/** Whether a story has a "How Mingo fixes it" page: the assistant has steps to run for it, and it was not withdrawn. */
export function hasSecurityStoryFixPage(
  story: Pick<SecurityStory, 'script'> & Partial<Pick<SecurityStory, 'withdrawn'>>,
): boolean {
  return !story.withdrawn && !!story.script && story.script.steps.length > 0;
}

/**
 * THE address "See how Mingo fixes it" opens, from the story and the address of its page (`storyHref`, as the host's
 * link rule gives it): the story's own "How Mingo fixes it" page on a host that says it has those (`fixPage`), else the
 * steps on the story's page. Null for a story with nothing to fix, which offers no such link.
 */
export function securityStoryAgentFixHref(
  story: Pick<SecurityStory, 'script' | 'steps'> & Partial<Pick<SecurityStory, 'withdrawn'>>,
  storyHref: string,
  { fixPage = false }: { fixPage?: boolean } = {},
): string | null {
  if (story.withdrawn) return null;
  if (fixPage && hasSecurityStoryFixPage(story)) return securityStoryFixPageHref(storyHref);
  return story.steps.length > 0 ? `${storyHref.split('#', 1)[0]}#${SECURITY_STORY_STEPS_SECTION_ID}` : null;
}

/** A CVE id as its record names it (`CVE-2025-53770`): the year, then four or more digits. */
const CVE_ID_PATTERN = /^CVE-\d{4}-\d{4,}$/;

/** A CVE id in its one spelling (upper case, no spaces), or null for anything that is not one. */
export function normalizeCveId(value: string | null | undefined): string | null {
  const id = (value ?? '').trim().toUpperCase();
  return CVE_ID_PATTERN.test(id) ? id : null;
}

/** Where a site's CVE pages live (one page per CVE its stories cite), when the host serves them. */
export const SECURITY_STORY_CVE_BASE_PATH = '/cves';

/** THE address of a CVE's page on a site that serves them: `<basePath>/<CVE id>`. */
export function securityStoryCvePath(cveId: string, basePath: string = SECURITY_STORY_CVE_BASE_PATH): string {
  return `${basePath}/${encodeURIComponent(cveId)}`;
}

/** Where a CVE's page reads its data: under the host's story API (`<endpoint>/cves/<CVE id>`). */
export function securityStoryCveApiPath(endpoint: string, cveId: string): string {
  return `${endpoint}/cves/${encodeURIComponent(cveId)}`;
}

/** A CVE's entry in the US National Vulnerability Database (NVD), the official record a CVE page links to. */
export function nvdCveUrl(cveId: string): string {
  return `https://nvd.nist.gov/vuln/detail/${encodeURIComponent(cveId)}`;
}

/** A CVE's record on cve.org (the CVE Program's own page). */
export function cveRecordUrl(cveId: string): string {
  return `https://www.cve.org/CVERecord?id=${encodeURIComponent(cveId)}`;
}

/** A weakness's page in MITRE's CWE list (`CWE-95`); the list itself for an id it cannot read. */
export function cweUrl(cweId: string): string {
  const n = /^CWE-(\d+)$/i.exec(cweId.trim())?.[1];
  return n ? `https://cwe.mitre.org/data/definitions/${n}.html` : 'https://cwe.mitre.org/';
}
