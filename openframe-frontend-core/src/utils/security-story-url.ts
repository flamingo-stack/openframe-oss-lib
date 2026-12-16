/**
 * The addresses of a security story (design doc #107): urgency in a URL, the list and story paths, the Mingo command and
 * the MCP call that reads a story. The shape is `types/security-story`.
 */

import { recordHref } from '../chat-protocol/record-link';
import {
  SECURITY_STORY_DOCUMENT_TYPE,
  SECURITY_STORY_URGENCIES,
  type SecurityStoryScript,
  type SecurityStoryUrgency,
} from '../types/security-story';
import { openFrameAppLink } from './openframe-app-link';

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
/** The command word of every story's Mingo command (`securityStoryMingoCommand`), drawn apart from the slug by a window. */
export const SECURITY_STORY_MINGO_COMMAND = '/opensec';

/**
 * THE Mingo command of a story: `/opensec <slug>` (design doc #104, 8.1). One command for every story, the story named by
 * its slug; the play stays on the story's row, and its own name is never a command.
 */
export function securityStoryMingoCommand(slug: string): string {
  return `${SECURITY_STORY_MINGO_COMMAND} ${slug}`;
}

/**
 * Fix with OpenFrame Mingo opens the desktop app with this link; it carries the story's command
 * (`securityStoryMingoCommand`) and the source tag the HOST names (the site the reader came from).
 */
export function securityStoryFixLink(slug: string, source: string): string {
  return openFrameAppLink('mingo/script', { name: securityStoryMingoCommand(slug), source });
}

/** Where a story's page lives when the host wires no content link rule (`composeContentUrl`). */
export const SECURITY_STORY_BASE_PATH = '/stories';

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

/**
 * A story's Mingo playbook as an agent reads it over MCP, the way an API product shows the call behind each action:
 * the JSON-RPC request (`tools/call` `retrieve_docs` for the story's record) and the playbook it returns (the command,
 * the prompt and each step, with the one that waits for the person's OK). Every value is the story's own; the host names
 * its MCP server's address.
 */
export function securityStoryMcpCall(args: {
  storyId: string;
  slug: string;
  script: SecurityStoryScript;
  mcpUrl: string;
}): {
  request: string;
  playbook: string;
} {
  const request = {
    jsonrpc: '2.0',
    id: 1,
    method: 'tools/call',
    params: { name: 'retrieve_docs', arguments: { sourceId: recordHref(SECURITY_STORY_DOCUMENT_TYPE, args.storyId) } },
  };
  const playbook = {
    command: securityStoryMingoCommand(args.slug),
    prompt: args.script.prompt,
    steps: args.script.steps.map(s => ({ text: s.text, waitsForOk: s.waitsForOk })),
  };
  return {
    request: `// POST ${args.mcpUrl}\n${JSON.stringify(request, null, 2)}`,
    playbook: `// The story comes back with its Mingo playbook\n${JSON.stringify(playbook, null, 2)}`,
  };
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
