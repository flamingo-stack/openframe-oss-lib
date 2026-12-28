/**
 * The words and classes of a security story (design doc #107): its labels and the copy every surface says the same way
 * (a fix's disruption is `fix-disruption-copy`). Server-safe: a server page reads these too. The shape is
 * `types/security-story`.
 */

import {
  SECURITY_STORY_URGENCIES,
  type SecurityStoryFigure,
  type SecurityStoryImpact,
  type SecurityStoryKind,
  type SecurityStoryPostRole,
  type SecurityStoryTrend,
  type SecurityStoryUrgency,
} from '../types/security-story';
import { formatCompactMetric } from './format';
import { BRAND_NAME } from './platform-identity';

/** How each urgency reads, and what it means (OpenSec's editorial guidelines, section 5). THE labels: the site, the desk, RSS and email read them. */
export const SECURITY_STORY_URGENCY_LABELS: Record<SecurityStoryUrgency, string> = {
  act_today: 'Act today',
  this_week: 'This week',
  watch: 'Keep an eye on',
};
export const SECURITY_STORY_URGENCY_MEANINGS: Record<SecurityStoryUrgency, string> = {
  act_today: 'A named source reports attacks now, and there is a fix you can apply.',
  this_week: 'A fix exists and no source reports attacks yet. Do not leave it longer.',
  watch: 'Good to know. No action needed yet.',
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
/** The link to the site's page on how its stories are edited and checked. */
export const HOW_WE_CHECK = 'How we check stories';
/** The agent a story's fix runs in: its identity (name, icon) is read by this slug. */
export const SECURITY_STORY_AGENT = 'mingo';
/**
 * The label of the one action every story surface offers. The assistant is named by its identity (`agentName`, read from
 * the server: `useAgentIdentityName` in a component), never typed.
 */
export function fixWithAgentLabel(agentName: string): string {
  return `Fix with OpenFrame ${agentName}`;
}
/** The link to how the assistant fixes a story (its address is `securityStoryAgentFixHref`), named by its identity. */
export function seeHowAgentFixesLabel(agentName: string): string {
  return `See how ${agentName} fixes it`;
}
/** The label of the email of a story's steps, wherever it is offered (the story's rail, the Fix dialog). */
export const EMAIL_STEPS_LABEL = 'Email these steps to my IT person';
/** The label of the free trial, wherever a story offers it. */
export const TRY_OPENFRAME_FREE_LABEL = 'Try OpenFrame free';
/**
 * What the assistant is, said beside every Fix button (the reader has never heard of it), named by its identity. The
 * host's price line follows it (`FixWithMingoNote`).
 */
export function agentLine(agentName: string): string {
  return `${agentName} is OpenFrame's assistant. ${agentActsLine('It')}`;
}
/**
 * What the assistant does about a story, the same words wherever it is said (under the Fix button, in its window, on the
 * story page, a host's hero): it acts on the threat at once, on its own (finds and checks the computers), and the fix
 * itself waits for the person's OK. `subject` is who acts: the assistant's name, or "It" after a sentence that named it.
 */
export function agentActsLine(subject: string): string {
  return `${subject} acts on a threat at once: it finds and checks your affected computers on its own, then fixes them as soon as you say OK.`;
}
/** What OpenFrame and its assistant are, the first words of the Fix dialog (the host's price line follows it). */
export function fixWithAgentIntro(agentName: string): string {
  return `OpenFrame is ${BRAND_NAME}'s IT app; ${agentName} is its assistant.`;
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

/** The label over what a story puts at risk (the impact box's first line), on the page and in its PDF. */
export const SECURITY_STORY_AT_RISK_LABEL = 'What this puts at risk';

/** The label over a story's fix wherever it is named (the story's action rail, the recap email). */
export const SECURITY_STORY_FIX_LABEL = 'The fix';

/** The words before who a story is for, on its cards ("For you if your company runs GeoServer"). */
export const SECURITY_STORY_FOR_YOU_LABEL = 'For you if';

/** The anchors of a story's fix on its page: what a person does, and the assistant doing the same. */
export const SECURITY_STORY_STEPS_SECTION_ID = 'story-steps';
export const SECURITY_STORY_AGENT_SECTION_ID = 'story-agent';
/** The heading over it, on the page and in the PDF; the short label is the level's. */
/** The disruption section's anchor on the story page: the cost grid's disruption tile links to it. */
export const SECURITY_STORY_DISRUPTION_SECTION_ID = 'story-disruption';
export const SECURITY_STORY_DISRUPTION_TITLE = 'What fixing it may disrupt';
/** The labels of who a story touches, on the page and in its PDF. */
export const SECURITY_STORY_AFFECTS_LABELS = { affected: 'Affected', notAffected: 'Not affected' } as const;

/** A story's sections, by the heading the page and its PDF both print. */
export const SECURITY_STORY_SECTION_TITLES = {
  affects: 'Who this affects',
  happened: 'What happened',
  cost: 'What it could cost a company like yours',
  steps: 'What to do',
  software: 'The software with the problem',
  itDetails: 'For your IT person',
  sources: 'Sources',
} as const;

/** The cost box's figure tiles, in order, on the page and in its PDF. */
export const SECURITY_STORY_IMPACT_LABELS = { money: 'Money', time: 'Time', law: 'Customers and law' } as const;

/** A sum of money a story states: a currency sign, then the amount, written out or in words ("$142,000", "$4.88 million"). */
const MONEY_VALUE = /^([$€£¥])\s?(\d[\d,]*(?:\.\d+)?)\s*(thousand|million|billion|k|m|bn|b)?$/i;
const MONEY_WORD_SCALE: Record<string, number> = {
  thousand: 1e3,
  k: 1e3,
  million: 1e6,
  m: 1e6,
  billion: 1e9,
  bn: 1e9,
  b: 1e9,
};
/**
 * THE way a story draws a sum of money: short, with K, M or B ("$142K", "$4.9M"), so a figure fits its tile whole and is
 * never cut. A story states its money as text, so this reads the amount from it and writes it with the lib's compact
 * money formatter (`formatCompactMetric`). A sum under a thousand, and any value that is not a plain sum (a range, a
 * phrase), is drawn as written.
 */
export function compactMoneyValue(value: string): string {
  const match = MONEY_VALUE.exec(value.trim());
  if (!match) return value;
  const [, sign, digits, word] = match;
  const amount = Number(digits.replace(/,/g, '')) * (word ? MONEY_WORD_SCALE[word.toLowerCase()] : 1);
  if (!Number.isFinite(amount) || amount < 1000) return value;
  return formatCompactMetric(amount, 'currency', { prefix: sign });
}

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
