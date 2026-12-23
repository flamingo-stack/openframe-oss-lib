import {
  agentActsLine,
  agentLine,
  EMAIL_STEPS_LABEL,
  fixWithAgentLabel,
  SECURITY_STORY_SECTION_TITLES,
} from '../../../utils/security-story-copy';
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
 * What the Fix button does on this host. A site's reader may not have OpenFrame: the button opens a window that starts
 * the app or offers it. A host that has Mingo itself (the OpenFrame app) runs the story's command there, with no window,
 * no download and no price.
 */
export type SecurityStoryFixHost =
  | {
      /** Where "try OpenFrame free" goes; the story's campaign tags are added. */
      downloadUrl: string;
      /** The host's source tag (the site the reader came from), on every Fix and try-free link. */
      sourceTag: string;
      /** The host's price line for the Fix button ("Free for 30 days, then …"); the lib types no number. */
      priceLine?: string | null;
      runInMingo?: undefined;
    }
  | {
      /** Hands the story's command (`/opensec <slug>`) to the host's own Mingo. */
      runInMingo: (command: string) => void;
      downloadUrl?: undefined;
      sourceTag?: undefined;
      priceLine?: undefined;
    };

/**
 * What only the host knows about a story page: where its actions lead and the words it states about itself. The lib
 * names no site.
 */
export type SecurityStoryHostFacts = SecurityStoryFixHost & {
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
  /** The address of a CVE's page on a host whose pages are not `<base>/<CVE id>`; wins over `cveBasePath`. */
  cveHref?: (cveId: string) => string;
  /** The host's page on how its stories are fact checked (its editorial guidelines), linked from the story's byline. */
  factCheckPolicyHref?: string;
  /**
   * Whether the pages of the people who checked a story, whose addresses the story states, are on this host. Default
   * true; without them (`false`, an embedding app) their names are plain text.
   */
  checkerPages?: boolean;
};

/** The words of a story's page that depend on who reads it. */
export interface SecurityStoryReaderCopy {
  emailSteps: string;
  itDetailsTitle: string;
  /** The Fix button, by the assistant's name. */
  fixWith: (agentName: string) => string;
  /** The line under the Fix button, by the assistant's name. */
  agentNote: (agentName: string) => string;
}

const SITE_COPY: SecurityStoryReaderCopy = {
  emailSteps: EMAIL_STEPS_LABEL,
  itDetailsTitle: SECURITY_STORY_SECTION_TITLES.itDetails,
  fixWith: fixWithAgentLabel,
  agentNote: agentLine,
};

const OPENFRAME_COPY: SecurityStoryReaderCopy = {
  emailSteps: 'Email these steps',
  itDetailsTitle: 'Technical details',
  fixWith: agentName => `Fix with ${agentName}`,
  agentNote: agentActsLine,
};

/**
 * A site's reader is a business owner who hands the steps to an IT person and has never heard of the assistant. In
 * OpenFrame (`runInMingo`) the reader IS that IT person and works beside the assistant, so neither is explained.
 */
export function securityStoryReaderCopy(host: Pick<SecurityStoryFixHost, 'runInMingo'>): SecurityStoryReaderCopy {
  return host.runInMingo ? OPENFRAME_COPY : SITE_COPY;
}
