/**
 * The addresses of a security story (design doc #107): urgency in a URL, the list and story paths, the link that
 * opens its playbook in OpenFrame, and the MCP call that reads a story. The shape is `types/security-story`.
 */

import { recordHref } from '../chat-protocol/record-link';
import {
  SECURITY_STORY_DOCUMENT_TYPE,
  SECURITY_STORY_URGENCIES,
  type SecurityStoryScript,
  type SecurityStoryUrgency,
} from '../types/security-story';
import { mingoPlaybookLink } from './openframe-app-link';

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
/**
 * Fix with OpenFrame Mingo opens the desktop app with this link: Mingo, with the story's command (`script.command`) in
 * its message box, and the source tag the HOST names (the site the reader came from). The person sends it.
 */
export function securityStoryFixLink(command: string, source: string): string {
  return mingoPlaybookLink(command, source);
}

/** Where a story's page lives when the host wires no content link rule (`composeContentUrl`). */
export const SECURITY_STORY_BASE_PATH = '/stories';

/**
 * A story's Mingo playbook as an agent reads it over MCP, the way an API product shows the call behind each action:
 * the JSON-RPC request (`tools/call` `retrieve_docs` for the story's record) and the playbook it returns (the command,
 * the prompt and each step, with the one that waits for the person's OK). Every value is the story's own; the host names
 * its MCP server's address.
 */
export function securityStoryMcpCall(args: { storyId: string; script: SecurityStoryScript; mcpUrl: string }): {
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
    command: args.script.command,
    prompt: args.script.prompt,
    steps: args.script.steps.map(s => ({ text: s.text, waitsForOk: s.waitsForOk })),
  };
  return {
    request: `// POST ${args.mcpUrl}\n${JSON.stringify(request, null, 2)}`,
    playbook: `// The story comes back with its Mingo playbook\n${JSON.stringify(playbook, null, 2)}`,
  };
}
