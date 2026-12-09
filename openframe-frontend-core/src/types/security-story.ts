/**
 * OpenSec security stories (design doc #107): the public shape every surface reads. The OpenSec site, the hub's
 * `GET /api/stories` and `GET /api/stories/{slug}`, RSS, MCP and any host that embeds the story pages read this one
 * type; the backoffice writes it. Nothing here is OpenSec-specific wording: copy lives in `SECURITY_STORY_COPY`.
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
  /** The `/name` in Mingo and the MCP prompt name. */
  name: string;
  prompt: string;
  asksFor: string;
  steps: { text: string; waitsForOk: boolean }[];
  example: string | null;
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
  /** "For you": who is affected, in one line. */
  forYou: string | null;
  firstReportedAt: string | null;
  publishedAt: string | null;
  checkedAt: string | null;
  softwareNames: string[];
  cveIds: string[];
  /** Who is talking about it: the evidence's distinct authors, at most four. */
  voices: { name: string; handle: string | null }[];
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
}

export interface SecurityStoryListResponse {
  data: SecurityStorySummary[];
  count: number;
}

/** Fix with OpenFrame Mingo opens the desktop app with this link; it carries only the prompt name and the source tag. */
export function securityStoryFixLink(scriptName: string, source = 'opensec'): string {
  return `openframe-console://mingo/script?name=${encodeURIComponent(scriptName)}&source=${encodeURIComponent(source)}`;
}

/** The verdict the answers give, or null while a visible question is unanswered. */
export function securityStoryVerdict(
  story: Pick<SecurityStory, 'questions' | 'verdicts'>,
  answers: Partial<Record<string, SecurityStoryAnswer>>,
): SecurityStoryVerdict | null {
  const visible = visibleSecurityStoryQuestions(story.questions, answers);
  if (visible.some(q => !answers[q.id])) return null;
  for (const verdict of story.verdicts) {
    const holds = Object.entries(verdict.when).every(([id, accepted]) => {
      const answer = answers[id];
      return !!answer && !!accepted && accepted.includes(answer);
    });
    if (holds) return verdict;
  }
  return null;
}

/** The questions shown for the answers so far (a question with `showIf` waits for its condition). */
export function visibleSecurityStoryQuestions(
  questions: SecurityStoryQuestion[],
  answers: Partial<Record<string, SecurityStoryAnswer>>,
): SecurityStoryQuestion[] {
  return questions.filter(q => {
    if (!q.showIf) return true;
    const answer = answers[q.showIf.questionId];
    return !!answer && q.showIf.answers.includes(answer);
  });
}

/**
 * Stories a list page shows when the host states no `itemsPerPage`: the public API's own page size. Here, in the
 * server-safe types module, because a server page reads it too: exported from a client module, a server component
 * receives a client reference instead of the number.
 */
export const SECURITY_STORIES_PAGE_SIZE = 20;
