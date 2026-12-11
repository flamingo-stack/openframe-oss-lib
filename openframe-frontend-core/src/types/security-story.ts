/**
 * Security stories (design doc #107): the public shape every surface reads. A host's site, its
 * `GET /api/stories` and `GET /api/stories/{slug}`, RSS, MCP and any host that embeds the story pages read this one
 * type; the backoffice writes it. Nothing here names a site: what only a host knows comes as props.
 */

/** How soon to act. Three levels only (writing rule 5). */
export const SECURITY_STORY_URGENCIES = ['act_today', 'this_week', 'watch'] as const;
export type SecurityStoryUrgency = (typeof SECURITY_STORY_URGENCIES)[number];

/** New reports this month against last. */
export const SECURITY_STORY_TRENDS = ['rising', 'steady', 'cooling'] as const;
export type SecurityStoryTrend = (typeof SECURITY_STORY_TRENDS)[number];

/** What kind of harm the story is about (design doc #107, section 5). */
export const SECURITY_STORY_KINDS = ['weakness', 'ransomware', 'supplier_breach', 'malicious_update', 'scam'] as const;
export type SecurityStoryKind = (typeof SECURITY_STORY_KINDS)[number];

/** An answer to a "Does this affect you?" question. */
export const SECURITY_STORY_ANSWERS = ['yes', 'no', 'not_sure'] as const;
export type SecurityStoryAnswer = (typeof SECURITY_STORY_ANSWERS)[number];

/** The role a post plays in a story's evidence. */
export const SECURITY_STORY_POST_ROLES = ['announcement', 'independent_check', 'how_to_check', 'news'] as const;
export type SecurityStoryPostRole = (typeof SECURITY_STORY_POST_ROLES)[number];

/** Who a ready-to-send message is for. */
export const SECURITY_STORY_MESSAGE_AUDIENCES = ['it_provider', 'staff_checking', 'staff_fixed', 'customers'] as const;
export type SecurityStoryMessageAudience = (typeof SECURITY_STORY_MESSAGE_AUDIENCES)[number];

/** A study a figure is taken from (rule 3: never a figure without its source). */
export interface SecurityStoryStudy {
  name: string;
  url: string;
}

/** One figure of the business impact box. `study` is null only for a figure taken from the story itself. */
export interface SecurityStoryFigure {
  value: string;
  label: string;
  study: SecurityStoryStudy | null;
}

/** The money figure for a company of one revenue band, picked by the reader. */
export interface SecurityStoryRevenueBand {
  key: string;
  label: string;
  figure: SecurityStoryFigure;
}

/** "What it could cost a company like yours": four tiles (section 4b). */
export interface SecurityStoryImpact {
  /** A figure for this kind of incident; null means the reader's revenue band figure stands in. */
  money: SecurityStoryFigure | null;
  time: SecurityStoryFigure | null;
  data: { value: string; label: string } | null;
  law: SecurityStoryFigure | null;
  /** One more figure shown under the tiles. */
  note: SecurityStoryFigure | null;
  /** The average incident by revenue, the picker's options. Every story carries the same bands. */
  revenueBands: SecurityStoryRevenueBand[];
}

/** A highlight and the evidence positions (1-based) it rests on. */
export interface SecurityStoryHighlight {
  text: string;
  refs: number[];
}

/** A yes/no question. `showIf` hides it until another question has one of the listed answers. */
export interface SecurityStoryQuestion {
  id: string;
  question: string;
  howToFind: string;
  showIf: { questionId: string; answers: SecurityStoryAnswer[] } | null;
}

/**
 * What the answers mean. Verdicts are tried in order; the first whose every condition holds is shown. A verdict with
 * no conditions is the fallback. `notAffected` folds the steps and messages away.
 */
export interface SecurityStoryVerdict {
  when: Partial<Record<string, SecurityStoryAnswer[]>>;
  notAffected: boolean;
  text: string;
}

/** A step: what to do, then who does it and how long it takes (rule 4). */
export interface SecurityStoryStep {
  action: string;
  who: string;
}

export interface SecurityStoryMessage {
  audience: SecurityStoryMessageAudience;
  title: string;
  body: string;
}

/** A piece of software the story is about, as the directory lists it. */
export interface SecurityStorySoftware {
  vendorId: number | null;
  name: string;
  /** The directory page, absolute; null when the directory does not list it. */
  url: string | null;
  alternatives: { name: string; url: string | null }[];
}

/** An open-source tool from the directory that helps fix or spot the problem. */
export interface SecurityStoryHelp {
  name: string;
  url: string | null;
  why: string;
  what: string | null;
}

/** A post, an official entry or a link the story rests on. `position` is what highlights cite. */
export interface SecurityStoryEvidence {
  position: number;
  kind: 'post' | 'official' | 'link';
  url: string;
  title: string | null;
  authorName: string | null;
  authorHandle: string | null;
  publisher: string | null;
  /**
   * The source's own picture: a post's author avatar, else the publisher's site icon. Null draws the
   * name's initials.
   */
  avatarUrl: string | null;
  role: SecurityStoryPostRole | null;
  publishedAt: string | null;
  text: string | null;
  /** True when we could only summarise the post: the page says so. */
  isSummary: boolean;
}

/** Fix with OpenFrame Mingo: the story's prompt and the steps it asks Mingo to take. */
export interface SecurityStoryScript {
  /** The play's title. Never a command: a story's command is `/opensec <slug>` (`securityStoryMingoCommand`). */
  name: string;
  prompt: string;
  asksFor: string;
  steps: { text: string; waitsForOk: boolean }[];
  example: string | null;
}

/** The editor who checked a story: their name, picture and author page (null when they have none). */
export interface SecurityStoryEditor {
  name: string;
  avatarUrl: string | null;
  href: string | null;
}

export interface SecurityStoryChange {
  date: string;
  note: string;
}

/** A story as the list shows it. */
export interface SecurityStorySummary {
  id: string;
  slug: string;
  /** The story's page, absolute (the owning platform's address). */
  url: string;
  title: string;
  /** The name researchers or the press gave the threat (NemesIIS), when a source gives one; absent or null when none does. */
  threatName?: string | null;
  /** A label of a few words that tells this story from the others: its tab and compact cards. Absent on older stories. */
  shortTitle?: string | null;
  subtitle: string | null;
  urgency: SecurityStoryUrgency;
  trend: SecurityStoryTrend | null;
  kind: SecurityStoryKind;
  fixLine: string | null;
  highlights: SecurityStoryHighlight[];
  /** "For you": who is affected, in one short line a business owner recognises themselves in. */
  forYou: string | null;
  firstReportedAt: string | null;
  publishedAt: string | null;
  checkedAt: string | null;
  softwareNames: string[];
  /** The directory's logo of the software the story is about; null when the directory does not list it. */
  softwareLogo: { name: string; url: string } | null;
  /** The story's own line icon, drawn by the AI (paths on a 24 by 24 grid, `SECURITY_STORY_ICON`); null when it has none. */
  icon: string[] | null;
  /** The story's AI illustration (16:9), or null until it is drawn. */
  coverUrl: string | null;
  cveIds: string[];
  /** Who is talking about it: the evidence's distinct authors, at most four. */
  voices: { name: string; handle: string | null }[];
  /** Where it was reported: the evidence's distinct authors and publishers with their pictures, at most five (a card's
   *  sources row). */
  sources: { name: string; avatarUrl: string | null }[];
  postCount: number;
  linkCount: number;
  /** Stop: no longer updated (archived) or withdrawn because it was wrong. */
  noLongerUpdated: boolean;
  withdrawn: boolean;
}

/** A story in full. */
export interface SecurityStory extends SecurityStorySummary {
  whoAffected: string | null;
  notAffected: string | null;
  whatHappened: string | null;
  whyHere: string | null;
  questions: SecurityStoryQuestion[];
  verdicts: SecurityStoryVerdict[];
  steps: SecurityStoryStep[];
  messages: SecurityStoryMessage[];
  impact: SecurityStoryImpact;
  script: SecurityStoryScript | null;
  /** What fixing it may disrupt; null only on a story the writer has not answered it for yet. */
  fixDisruption: SecurityStoryFixDisruption | null;
  software: SecurityStorySoftware[];
  helps: SecurityStoryHelp[];
  evidence: SecurityStoryEvidence[];
  officialEvidence: { label: string; date: string | null; url: string } | null;
  stats: { voices: number; outlets: number };
  itDetails: { label: string; value: string }[];
  changes: SecurityStoryChange[];
  correctionNote: string | null;
  correctedAt: string | null;
  /** Where the story is drafted from and who checked it, as the page states it. */
  checkedBy: string | null;
  /** The editor who checked it; left out by a host that names none. */
  checkedByEditor?: SecurityStoryEditor | null;
}

export interface SecurityStoryListResponse {
  data: SecurityStorySummary[];
  count: number;
  /** How many published stories each urgency holds (the list's filter pills); left out by a host that counts none. */
  urgencyCounts?: Partial<Record<SecurityStoryUrgency, number>>;
}

/**
 * Stories a list page shows when the host states no `itemsPerPage`: eight, which fills the wide grid exactly (the lead
 * card's two rows beside four cards, then a row of three), so a full page leaves no hole and the pager sits right under
 * it. Here, in the server-safe types module, because a server page reads it too: exported
 * from a client module, a server component receives a client reference instead of the number.
 */
export const SECURITY_STORIES_PAGE_SIZE = 8;
/**
 * What fixing it may disrupt: the downside of applying the fix, said for an owner before anyone runs it (patch tools'
 * "reboot required", Microsoft's "Known issues" and "Removal information", CSAF's `restart_required`, ITIL's change risk,
 * maintenance window and backout plan). Always answered: from the story's sources when they say it, else the writer's
 * judgment of how this kind of fix usually behaves (`refs` names the sources a value rests on).
 */
export const SECURITY_STORY_DISRUPTION_LEVELS = ['low', 'medium', 'high'] as const;
export type SecurityStoryDisruptionLevel = (typeof SECURITY_STORY_DISRUPTION_LEVELS)[number];
/** What restarts when the fix goes in (CSAF's `restart_required`: none, service, machine). */
export const SECURITY_STORY_FIX_RESTARTS = ['none', 'app', 'computer'] as const;
export type SecurityStoryFixRestart = (typeof SECURITY_STORY_FIX_RESTARTS)[number];
/** Whether the fix can be taken back out (a rollback or an uninstall). */
export const SECURITY_STORY_FIX_UNDOS = ['yes', 'no'] as const;
export type SecurityStoryFixUndo = (typeof SECURITY_STORY_FIX_UNDOS)[number];

export interface SecurityStoryFixDisruption {
  level: SecurityStoryDisruptionLevel;
  restart: SecurityStoryFixRestart;
  /** How long things are down while it is fixed, in plain words. */
  downtime: string;
  /** What may stop working or change after the fix (its known issues), in plain words. */
  mayStopWorking: string;
  undo: SecurityStoryFixUndo;
  /** When to do it ("Out of working hours", "Now, even in working hours"). */
  bestTime: string;
  /** The evidence positions (1-based) the values rest on; empty when they are the writer's judgment alone. */
  refs: number[];
}

/** The document type a story is, in every registry (cards, routes, chat). */
export const SECURITY_STORY_DOCUMENT_TYPE = 'security_advisory';
