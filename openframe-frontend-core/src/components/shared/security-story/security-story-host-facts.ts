import { SECURITY_STORY_BASE_PATH } from '../../../utils/security-story-url';

/** A story page's way back to the list. Default `{ label: 'All stories', href: '/stories' }`; `false` hides it. */
export type SecurityStoryBackButton = { label?: string; href?: string } | false;

/** The list page a story's back control and its "not found" state lead back to. */
export function securityStoryBackHref(backButton: SecurityStoryBackButton | undefined): string {
  return (backButton ? backButton.href : undefined) ?? SECURITY_STORY_BASE_PATH;
}

/** What a story's back control and its "not found" state call that list. */
export function securityStoryBackLabel(backButton: SecurityStoryBackButton | undefined): string {
  return (backButton ? backButton.label : undefined) ?? 'All stories';
}

/**
 * What only the host knows about a story page: where its actions lead and the words it states about itself. The lib
 * names no site.
 */
export interface SecurityStoryHostFacts {
  /** Where "try OpenFrame free" goes; the story's campaign tags are added. */
  downloadUrl: string;
  /** The host's source tag (the site the reader came from), on every Fix and try-free link. */
  sourceTag: string;
  /** The host's price line for the Fix button ("Free for 30 days, then …"); the lib types no number. */
  priceLine?: string | null;
  /** The host's disclosure under the Fix button (who makes the site, and what it sells). */
  disclosure?: string;
  /** Where else the Mingo prompt runs, the host's words ("and in your AI tool through our MCP server"). */
  mcpLine?: string;
  /** The host's MCP server address: the Mingo window then shows the MCP call that reads the playbook. */
  mcpUrl?: string;
  /** The host's page on adding its MCP server to an AI tool, linked under the MCP view. */
  mcpSetupHref?: string;
  /** The story as a PDF (the host's file route), offered as a quiet download beside the story's first line. */
  pdfUrl?: string;
  /**
   * Where the host's CVE pages live (`SECURITY_STORY_CVE_BASE_PATH`): each CVE id in "Details for your IT person" then
   * links to its page. Left out when the host has none.
   */
  cveBasePath?: string;
  /** The host's page on how its stories are fact checked (its editorial guidelines), linked from the story's byline. */
  factCheckPolicyHref?: string;
}
