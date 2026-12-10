/** The breadcrumb's way back to the list. Default `{ label: 'Latest', href: '/stories' }`; `false` hides the link. */
export type SecurityStoryBackButton = { label?: string; href?: string } | false;

/** Where a story's breadcrumb leads when the host names no list page. */
export const SECURITY_STORY_LIST_HREF = '/stories';

/** The list page a story's breadcrumb and its "not found" state lead back to. */
export function securityStoryBackHref(backButton: SecurityStoryBackButton | undefined): string {
  return (backButton ? backButton.href : undefined) ?? SECURITY_STORY_LIST_HREF;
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
  /** The margin report's page; left out when the host has none. */
  marginReportHref?: string;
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
}
