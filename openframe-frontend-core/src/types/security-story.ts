/**
 * Security stories (design doc #107): the public shape every surface reads. A host's site, its
 * `GET /api/stories` and `GET /api/stories/{slug}`, RSS, MCP and any host that embeds the story pages read this one
 * type; the backoffice writes it. Nothing here names a site: what only a host knows comes as props.
 */

import { recordHref } from '../chat-protocol/record-link';
import { BRAND_NAME } from '../utils/platform-identity';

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

/** How each urgency reads, and what it means (appendix C). THE labels: the site, the desk, RSS and email read them. */
export const SECURITY_STORY_URGENCY_LABELS: Record<SecurityStoryUrgency, string> = {
  act_today: 'Act today',
  this_week: 'This week',
  watch: 'Keep an eye on',
};
export const SECURITY_STORY_URGENCY_MEANINGS: Record<SecurityStoryUrgency, string> = {
  act_today: 'Criminals are using it now.',
  this_week: 'A fix exists and attacks are likely.',
  watch: 'Worth knowing. No action yet.',
};
/** An urgency in a URL (`?urgency=act-today`), as RSS, the API and the list page spell it. */
/**
 * How each urgency is coloured, as a `StatusBadge` colour scheme: a filled red only for what needs action today (the
 * loudest signal on any story surface), soft orange for this week, neutral for keep an eye on. THE table: the site's badges
 * and the desk's read it.
 */
export const SECURITY_STORY_URGENCY_BADGE: Record<SecurityStoryUrgency, 'error' | 'orangeSoft' | 'default'> = {
  // The soft red: a list of urgent stories reads calm, never a wall of alarms; the word and the sign say it.
  act_today: 'error',
  // Orange, never the warning yellow: yellow is the one call to action's (Sign up free).
  this_week: 'orangeSoft',
  watch: 'default',
};
/**
 * THE inline link of a story's text (a named piece of software, an official source, "How to connect"): the text's own
 * colour, underlined, the accent on hover. Story surfaces and the host pages around them read this one class. Here, in
 * the server-safe types module, so a server page reads the class itself (the components barrel is a client module).
 */
export const INLINE_LINK_CLASS = 'text-ods-text-primary underline underline-offset-4 hover:text-ods-accent';
/** The same link in a quiet line (a source, a study, a highlight's reference): secondary text, primary on hover. */
export const QUIET_LINK_CLASS =
  'text-ods-text-secondary underline underline-offset-4 text-h6 hover:text-ods-text-primary';
/** The label of the one action every story surface offers. */
export const FIX_WITH_MINGO_LABEL = 'Fix with OpenFrame Mingo';
/** The label of the email of a story's steps, wherever it is offered (the story's rail, the Fix dialog). */
export const EMAIL_STEPS_LABEL = 'Email these steps to my IT person';
/** The label of the free trial, wherever a story offers it. */
export const TRY_OPENFRAME_FREE_LABEL = 'Try OpenFrame free';
/**
 * What Mingo is, said beside every Fix button (the reader has never heard of it). The host's price line follows it
 * (`FixWithMingoNote`).
 */
export const MINGO_LINE = "Mingo is OpenFrame's assistant. It checks first and changes nothing without your OK.";
/** What OpenFrame and Mingo are, the first words of the Fix dialog (the host's price line follows it). */
export const FIX_WITH_MINGO_INTRO = `OpenFrame is ${BRAND_NAME}'s IT app; Mingo is its assistant.`;
/** The promise that closes the Fix dialog's intro. */
export const NOTHING_CHANGES_WITHOUT_OK = 'Nothing changes without your OK.';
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
/** How many stories the urgency counts hold together (the list's "All", the filter's threshold). */
export function urgencyTotal(counts: Partial<Record<SecurityStoryUrgency, number>>): number {
  return SECURITY_STORY_URGENCIES.reduce((sum, u) => sum + (counts[u] ?? 0), 0);
}
export const SECURITY_STORY_TREND_LABELS: Record<SecurityStoryTrend, string> = {
  rising: 'Rising',
  steady: 'Steady',
  cooling: 'Cooling',
};
export const SECURITY_STORY_KIND_LABELS: Record<SecurityStoryKind, string> = {
  weakness: 'Software weakness',
  ransomware: 'Used by ransomware gangs',
  supplier_breach: 'Supplier breach',
  malicious_update: 'Malicious update',
  scam: 'Scam aimed at businesses',
};
export const SECURITY_STORY_POST_ROLE_LABELS: Record<SecurityStoryPostRole, string> = {
  announcement: 'Announcement',
  independent_check: 'Independent check',
  how_to_check: 'How to check',
  news: 'News',
};
export const SECURITY_STORY_ANSWER_LABELS: Record<SecurityStoryAnswer, string> = {
  yes: 'Yes',
  no: 'No',
  not_sure: 'Not sure',
};
export const SECURITY_STORY_MESSAGE_AUDIENCE_LABELS: Record<SecurityStoryMessageAudience, string> = {
  it_provider: 'To your IT provider, today',
  staff_checking: 'To staff, while you check',
  staff_fixed: 'To staff, once it is fixed',
  customers: 'To customers, only if their data was taken',
};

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
  return `openframe-console://mingo/script?name=${encodeURIComponent(securityStoryMingoCommand(slug))}&source=${encodeURIComponent(source)}`;
}

/**
 * Stories a list page shows when the host states no `itemsPerPage`: eight, which fills the wide grid exactly (the lead
 * card's two rows beside four cards, then a row of three), so a full page leaves no hole and the pager sits right under
 * it. Here, in the server-safe types module, because a server page reads it too: exported
 * from a client module, a server component receives a client reference instead of the number.
 */
export const SECURITY_STORIES_PAGE_SIZE = 8;
/** The label over what a story puts at risk (the impact box's first line), on the page and in its PDF. */
export const SECURITY_STORY_AT_RISK_LABEL = 'What this puts at risk';

/** The label over a story's fix wherever it is named (the story's action rail, the weekly recap email). */
export const SECURITY_STORY_FIX_LABEL = 'The fix';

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

/** The heading over it, on the page and in the PDF; the short label is the level's. */
/** The disruption section's anchor on the story page: the cost grid's disruption tile links to it. */
export const SECURITY_STORY_DISRUPTION_SECTION_ID = 'story-disruption';
export const SECURITY_STORY_DISRUPTION_TITLE = 'What fixing it may disrupt';
export const SECURITY_STORY_DISRUPTION_LABEL = 'Disruption';
export const SECURITY_STORY_DISRUPTION_LEVEL_LABELS: Record<SecurityStoryDisruptionLevel, string> = {
  low: 'Low',
  medium: 'Medium',
  high: 'High',
};
export const SECURITY_STORY_DISRUPTION_LEVEL_MEANINGS: Record<SecurityStoryDisruptionLevel, string> = {
  low: 'Little or no interruption; people keep working.',
  medium: 'A restart or a short break; plan when to do it.',
  high: 'Systems go down, something important may stop working, or it cannot be undone.',
};
/** A level as a `StatusBadge` colour scheme: neutral for low, orange for medium, red for high. */
export const SECURITY_STORY_DISRUPTION_BADGE: Record<SecurityStoryDisruptionLevel, 'error' | 'orangeSoft' | 'default'> =
  {
    low: 'default',
    // Orange, never the warning yellow: yellow is the one call to action's (Sign up free).
    medium: 'orangeSoft',
    high: 'error',
  };
export const SECURITY_STORY_FIX_RESTART_LABELS: Record<SecurityStoryFixRestart, string> = {
  none: 'No restart',
  app: 'Restarts the app only',
  computer: 'Restarts the computer or server',
};
export const SECURITY_STORY_FIX_UNDO_LABELS: Record<SecurityStoryFixUndo, string> = {
  yes: 'Can be undone',
  no: 'Cannot be undone',
};
/** The labelled facts of a fix's disruption, in the order every surface lists them (page, PDF, chat). */
export function securityStoryDisruptionFacts(d: SecurityStoryFixDisruption): { label: string; value: string }[] {
  return [
    { label: 'Restart', value: SECURITY_STORY_FIX_RESTART_LABELS[d.restart] },
    { label: 'Downtime', value: d.downtime },
    { label: 'May stop working', value: d.mayStopWorking },
    { label: 'Undo', value: SECURITY_STORY_FIX_UNDO_LABELS[d.undo] },
    { label: 'Best time', value: d.bestTime },
  ];
}
/** A sentence's text inside another sentence: its first letter lower case, a name ("Windows") kept. */
function lowerFirst(text: string): string {
  const t = text.trim().replace(/[.]+$/, '');
  return /^[A-Z][a-z]/.test(t) && !/^[A-Z][a-z]+[A-Z]/.test(t) ? t[0].toLowerCase() + t.slice(1) : t;
}

/**
 * The one line an operator reads before a Mingo run (under the run, the Fix dialog, the story's MCP text): "Before you
 * run (disruption: medium): restarts the computer or server; downtime: about 10 minutes; may stop working: nothing
 * expected; can be undone; best time: out of working hours."
 */
/**
 * The line a person reads under a Mingo run or in the Fix dialog: the level, the restart and whether it can be undone,
 * the three facts that decide whether to run it now (the page's table holds the rest).
 */
export function securityStoryBeforeYouRunSummary(d: SecurityStoryFixDisruption): string {
  return `Before you run: ${SECURITY_STORY_DISRUPTION_LEVEL_LABELS[d.level].toLowerCase()} ${SECURITY_STORY_DISRUPTION_LABEL.toLowerCase()}, ${SECURITY_STORY_FIX_RESTART_LABELS[d.restart].toLowerCase()}, ${SECURITY_STORY_FIX_UNDO_LABELS[d.undo].toLowerCase()}.`;
}

/** Every fact in one sentence, for a reader with no table beside it (the chat's record, the second check). */
export function securityStoryBeforeYouRun(d: SecurityStoryFixDisruption): string {
  const parts = [
    SECURITY_STORY_FIX_RESTART_LABELS[d.restart].toLowerCase(),
    `downtime: ${lowerFirst(d.downtime)}`,
    `may stop working: ${lowerFirst(d.mayStopWorking)}`,
    SECURITY_STORY_FIX_UNDO_LABELS[d.undo].toLowerCase(),
    `best time: ${lowerFirst(d.bestTime)}`,
  ];
  return `Before you run (${SECURITY_STORY_DISRUPTION_LABEL.toLowerCase()}: ${SECURITY_STORY_DISRUPTION_LEVEL_LABELS[d.level].toLowerCase()}): ${parts.join('; ')}.`;
}

/** The labels of who a story touches, on the page and in its PDF. */
export const SECURITY_STORY_AFFECTS_LABELS = { affected: 'Affected', notAffected: 'Not affected' } as const;

/** A story's sections, by the heading the page and its PDF both print. */
export const SECURITY_STORY_SECTION_TITLES = {
  affects: 'Who this affects',
  happened: 'What happened',
  cost: 'What it could cost a company like yours',
  steps: 'What to do',
  itDetails: 'For your IT person',
  sources: 'Sources',
} as const;

/** The cost box's figure tiles, in order, on the page and in its PDF. */
export const SECURITY_STORY_IMPACT_LABELS = { money: 'Money', time: 'Time', law: 'Customers and law' } as const;

/**
 * THE money figure of a story's cost box: the story's own figure, else the chosen revenue band's average (the first
 * band when none is chosen, as in the PDF), else none. The page and the PDF both read it here.
 */
export function securityStoryMoneyFigure(
  impact: SecurityStoryImpact,
  bandKey?: string | null,
): SecurityStoryFigure | null {
  const band = impact.revenueBands.find(b => b.key === bandKey) ?? impact.revenueBands[0] ?? null;
  return impact.money ?? band?.figure ?? null;
}

/** The document type a story is, in every registry (cards, routes, chat). */
export const SECURITY_STORY_DOCUMENT_TYPE = 'security_advisory';
/** Where a story's page lives when the host wires no content link rule (`composeContentUrl`). */
export const SECURITY_STORY_BASE_PATH = '/stories';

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

/**
 * A story's icon: a few line paths the AI draws on one 24 by 24 grid, kept only when every path is drawing commands and
 * numbers (`isSecurityStoryIconPath`), drawn by the lib in the theme's colours (never an image a page cannot style).
 */
export const SECURITY_STORY_ICON = { viewBox: 24, maxPaths: 8, maxPathLength: 600 } as const;

const ICON_PATH_PATTERN = /^[MmLlHhVvCcSsQqTtAaZz0-9.,\s-]+$/;

/** A path the icon may draw: drawing commands and numbers only, starting with a move, within the length limit. */
export function isSecurityStoryIconPath(d: string): boolean {
  const path = d.trim();
  return (
    path.length > 1 &&
    path.length <= SECURITY_STORY_ICON.maxPathLength &&
    /^[Mm]/.test(path) &&
    ICON_PATH_PATTERN.test(path)
  );
}

/** A stored or written icon as the lib draws it: its valid paths, at most `maxPaths`, or null with none. */
export function securityStoryIconPaths(paths: readonly string[] | null | undefined): string[] | null {
  const kept = (paths ?? [])
    .map(d => d.trim())
    .filter(isSecurityStoryIconPath)
    .slice(0, SECURITY_STORY_ICON.maxPaths);
  return kept.length > 0 ? kept : null;
}
