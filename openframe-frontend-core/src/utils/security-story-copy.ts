/**
 * The words and classes of a security story (design doc #107): its labels, the copy every surface says the same way, the
 * fix's disruption sentences and the icon grammar. Server-safe: a server page reads these too. The shape is
 * `types/security-story`.
 */

import {
  SECURITY_STORY_URGENCIES,
  type SecurityStoryAnswer,
  type SecurityStoryDisruptionLevel,
  type SecurityStoryFigure,
  type SecurityStoryFixDisruption,
  type SecurityStoryFixRestart,
  type SecurityStoryFixUndo,
  type SecurityStoryImpact,
  type SecurityStoryKind,
  type SecurityStoryMessageAudience,
  type SecurityStoryPostRole,
  type SecurityStoryTrend,
  type SecurityStoryUrgency,
} from '../types/security-story';
import { BRAND_NAME } from './platform-identity';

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

/** The label over what a story puts at risk (the impact box's first line), on the page and in its PDF. */
export const SECURITY_STORY_AT_RISK_LABEL = 'What this puts at risk';

/** The label over a story's fix wherever it is named (the story's action rail, the weekly recap email). */
export const SECURITY_STORY_FIX_LABEL = 'The fix';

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
/** The facts of a fix's disruption, labelled, in the order every surface lists them (page, PDF, chat, loading rows). */
export const SECURITY_STORY_DISRUPTION_FACT_LABELS = [
  'Restart',
  'Downtime',
  'May stop working',
  'Undo',
  'Best time',
] as const;
/** The labelled facts of a fix's disruption (`SECURITY_STORY_DISRUPTION_FACT_LABELS`, in that order). */
export function securityStoryDisruptionFacts(d: SecurityStoryFixDisruption): { label: string; value: string }[] {
  const values = [
    SECURITY_STORY_FIX_RESTART_LABELS[d.restart],
    d.downtime,
    d.mayStopWorking,
    SECURITY_STORY_FIX_UNDO_LABELS[d.undo],
    d.bestTime,
  ];
  return SECURITY_STORY_DISRUPTION_FACT_LABELS.map((label, i) => ({ label, value: values[i] }));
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
