import {
  EMAIL_STEPS_LABEL,
  fixWithAgentLabel,
  SECURITY_STORY_SECTION_TITLES,
} from '../../../utils/security-story-copy';
import { SECURITY_STORY_BASE_PATH } from '../../../utils/security-story-url';
import type { ShareBarProps } from '../../features/share-bar';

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
      /** How many days OpenFrame is free for, said beside "Try OpenFrame free". */
      trialDays?: number | null;
      runInMingo?: undefined;
    }
  | {
      /** Hands the story's command (`/opensec <slug>`) to the host's own Mingo. */
      runInMingo: (command: string) => void;
      downloadUrl?: undefined;
      sourceTag?: undefined;
      priceLine?: undefined;
      trialDays?: undefined;
    };

/**
 * The share bar of a story's or a CVE's page (`ShareBar`), on a host whose pages anyone can open. Left out, as in
 * OpenFrame (its pages sit behind a login) and the desk's preview, the page draws none.
 */
export type SecurityStoryShare = Pick<ShareBarProps, 'feed'>;

/**
 * What only the host knows about a story page: where its actions lead and the words it states about itself. The lib
 * names no site.
 */
export type SecurityStoryHostFacts = SecurityStoryFixHost & {
  /** The host's disclosure beside the Fix button of the "How Mingo fixes it" page (that every step works without it). */
  disclosure?: string;
  /** The story as a PDF (the host's file route), offered as a quiet download beside the story's first line. */
  pdfUrl?: string;
  /**
   * Where the host's CVE pages live (`SECURITY_STORY_CVE_BASE_PATH`): each CVE id in "Details for your IT person" then
   * links to its page. Left out when the host has none.
   */
  cveBasePath?: string;
  /** The address of a CVE's page on a host whose pages are not `<base>/<CVE id>`; wins over `cveBasePath`. */
  cveHref?: (cveId: string) => string;
  /**
   * The host serves a "How Mingo fixes it" page under each story (`<story>/fix`): the links to it then open that page.
   * Left out, as in OpenFrame and the desk's preview, they lead to the steps on the story's own page.
   */
  fixPage?: boolean;
  /** The host's page on how its stories are fact checked (its editorial guidelines), linked from the byline and "How this story was made". */
  factCheckPolicyHref?: string;
  /** The story can be shared: the bar stands under the fix card. Never on a withdrawn story. */
  share?: SecurityStoryShare;
};

/** The words of a story's page that depend on who reads it. */
export interface SecurityStoryReaderCopy {
  emailSteps: string;
  itDetailsTitle: string;
  /** The Fix button, by the assistant's name. */
  fixWith: (agentName: string) => string;
}

const SITE_COPY: SecurityStoryReaderCopy = {
  emailSteps: EMAIL_STEPS_LABEL,
  itDetailsTitle: SECURITY_STORY_SECTION_TITLES.itDetails,
  fixWith: fixWithAgentLabel,
};

const OPENFRAME_COPY: SecurityStoryReaderCopy = {
  emailSteps: 'Email these steps',
  itDetailsTitle: 'Technical details',
  fixWith: agentName => `Fix with ${agentName}`,
};

/**
 * A site's reader is a business owner who hands the steps to an IT person and has never heard of the assistant. In
 * OpenFrame (`runInMingo`) the reader IS that IT person and works beside the assistant.
 */
export function securityStoryReaderCopy(host: Pick<SecurityStoryFixHost, 'runInMingo'>): SecurityStoryReaderCopy {
  return host.runInMingo ? OPENFRAME_COPY : SITE_COPY;
}
