/**
 * Security stories (design doc #107): the public shape every surface reads. A host's site, its
 * `GET /api/stories` and `GET /api/stories/{slug}`, RSS, MCP and any host that embeds the story pages read this one
 * type; the backoffice writes it. Nothing here names a site: what only a host knows comes as props.
 */

/** How soon to act. Three levels only (writing rule 5). */
import type { DisruptionLevel, FixDisruption } from './fix-disruption';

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
  /** The cost of this kind of incident by company revenue, the picker's options; empty when no study states it by revenue. */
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

/** Fix with OpenFrame Mingo: the story's AI playbook, its message and the steps it asks Mingo to take. */
export interface SecurityStoryScript {
  /** What a person sends to run it (`/opensec <slug>`), built by the host from the command's own row (`playbookCommand`). */
  command: string;
  prompt: string;
  asksFor: string;
  steps: { text: string; waitsForOk: boolean }[];
  example: string | null;
}

/** An editor who checked a story: their name, picture, author page (null when they have none) and job title. */
export interface SecurityStoryEditor {
  name: string;
  avatarUrl: string | null;
  href: string | null;
  /** What they do ("Security editor"), said after the name as a byline states a reviewer's credentials. */
  jobTitle?: string | null;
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
  /** The story's AI illustration (16:9), or null until it is drawn. */
  coverUrl: string | null;
  /** How much fixing it may disrupt (its `FixDisruption`'s level), or null until it is known: a card's badge. */
  disruptionLevel: DisruptionLevel | null;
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
  /**
   * The editors who checked it, the one who approved it first: everyone who checked the text that went live, finished
   * or not. Empty for a story checked by nobody yet; left out by a host that names none.
   */
  checkers?: SecurityStoryEditor[];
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
  fixDisruption: FixDisruption | null;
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
/** One exploited-flaws list's entry for a CVE (CISA's or VulnCheck's list of flaws known to be used in attacks). */
export interface SecurityStoryCveListing {
  /** Who keeps the list ("CISA", "VulnCheck"). */
  list: string;
  /** The flaw's name on the list. */
  name: string;
  vendor: string | null;
  product: string | null;
  /** The list's one technical sentence about it. */
  summary: string | null;
  /** When the list added it: the day it was known to be used in attacks. */
  addedAt: string | null;
  /** The entry on the list's own site. */
  url: string | null;
  /** The date US federal agencies must fix it by (CISA's list only). */
  dueDate: string | null;
  /** Whether ransomware gangs are known to use it: true known, false not known, null when the list does not say. */
  ransomware: boolean | null;
  /** The entry's status on the list now: `listed`, or `removed` when the list no longer has it (it is kept, never deleted). */
  status: SecurityStoryListingStatus;
  /** When we saw the list drop it; null while it is listed. */
  removedAt: string | null;
}

/** A listing's status on its list: still on it, or removed by the list's keeper. */
export type SecurityStoryListingStatus = 'listed' | 'removed';

/** A CVSS version a score was computed under, newest first in `SECURITY_STORY_CVSS_VERSIONS`. */
export type SecurityStoryCvssVersion = '4.0' | '3.1' | '3.0' | '2.0';
export const SECURITY_STORY_CVSS_VERSIONS: readonly SecurityStoryCvssVersion[] = ['4.0', '3.1', '3.0', '2.0'];

/** One CVSS score of a CVE, as its record states it. */
export interface SecurityStoryCvss {
  version: SecurityStoryCvssVersion;
  /** 0 to 10. */
  score: number;
  /** The record's rating (`CRITICAL`), null when it states none (the score's band is used then). */
  severity: string | null;
  /** The vector string (`CVSS:3.1/AV:N/AC:L/...`). */
  vector: string | null;
  /** Who scored it: the CVE's assigner (`cisco`) or `CISA-ADP`. */
  source: string;
  /** True when the CVE's own assigner (the CNA, usually the software's maker) scored it. */
  byAssigner: boolean;
}

/** CISA's decision points for a CVE (SSVC), from its record. */
export interface SecurityStoryCveSsvc {
  /** `none`, `poc` (public proof of concept) or `active` (used in attacks). */
  exploitation: string | null;
  /** `yes` when an attacker can run it at scale without a person in the loop. */
  automatable: string | null;
  /** `partial` or `total` control of the affected system. */
  technicalImpact: string | null;
}

/** One product a CVE affects, as its record lists it. */
export interface SecurityStoryCveAffected {
  vendor: string | null;
  product: string | null;
  /** Version ranges: from `from` (null or `0`: every earlier version) up to `before` (excluded) or `through` (included). */
  ranges: Array<{ from: string | null; before: string | null; through: string | null }>;
  /** Single versions listed as affected. */
  versions: string[];
}

/** One link a CVE record names. */
export interface SecurityStoryCveReference {
  url: string;
  name: string | null;
  /** The software maker's own advisory. */
  vendorAdvisory: boolean;
}

/** What a CVE's public record (cve.org, CVE JSON 5) says about it: what the CVE Program publishes and NVD republishes. */
export interface SecurityStoryCveRecord {
  /** The record's state: `published`, or `rejected` (the number was withdrawn; the record then holds only why). */
  state: 'published' | 'rejected';
  /** When the CVE was published. */
  publishedAt: string | null;
  /** When the record last changed. */
  updatedAt: string | null;
  /** Who assigned the CVE (its CNA, often the software's maker): `cisco`. */
  assigner: string | null;
  /** The assigner's one technical sentence about it. */
  description: string | null;
  /** Every CVSS score the record holds, the assigner's first, newest version first. */
  cvss: SecurityStoryCvss[];
  ssvc: SecurityStoryCveSsvc | null;
  /** The kind of weakness (CWE). */
  weaknesses: Array<{ id: string; name: string | null }>;
  affected: SecurityStoryCveAffected[];
  /** The record's links, the maker's advisories first. */
  references: SecurityStoryCveReference[];
}

/** NVD's analysis status of a CVE, as NVD names it (`Awaiting Analysis`, `Undergoing Analysis`, `Analyzed`, ...). */
export type SecurityStoryNvdStatus = string;

/** What NVD adds to a CVE's record: its analysis status, and its own CVSS scores and weaknesses when it has analysed it. */
export interface SecurityStoryCveNvd {
  status: SecurityStoryNvdStatus;
  /** When NVD last changed its entry. */
  lastModified: string | null;
  /** NVD's own scores (source `NVD`), never the assigner's it republishes. */
  cvss: SecurityStoryCvss[];
  /** NVD's own weaknesses. */
  weaknesses: Array<{ id: string; name: string | null }>;
}

/** FIRST's EPSS for a CVE: the chance it is used in attacks in the next 30 days. */
export interface SecurityStoryCveEpss {
  /** 0 to 1. */
  score: number;
  /** Share of scored CVEs with a lower score, 0 to 1. */
  percentile: number;
  /** The day it was scored. */
  date: string | null;
}

/**
 * What an editor wrote for one CVE's page. Each part is empty until it is written, and the page then says what the
 * CVE's records and stories say.
 */
export interface SecurityStoryCveText {
  /** The page's H1 ("CVE-2025-4123 in Grafana"). */
  heading: string | null;
  /** The sentence under the H1. */
  summary: string | null;
  /** What to do about it, in one line. */
  fix: string | null;
  /** What is affected, in the editor's words: it replaces the record's products and versions. */
  affected: string | null;
  /** The versions it is fixed in, one a line. */
  fixedIn: string[];
  /** Who has nothing to do. */
  notAffected: string | null;
  /** The page's description for search and link previews. */
  description: string | null;
  /** The maker's notice, or the best source found (a URL). */
  source: string | null;
  /** When an editor last checked this text against its source; null until one has. */
  lastChecked: string | null;
}

/**
 * A CVE's page (`GET <stories endpoint>/cves/<CVE id>`): what the exploited-flaws lists say about it and the published
 * stories that cite it. A CVE no published story cites has no page.
 */
export interface SecurityStoryCve {
  cveId: string;
  /**
   * The short product name an editor gave this CVE ("VMware Workstation and Fusion"), for one whose stories are about
   * several products. Absent or null: the page takes it from the stories (`cveSoftware`).
   */
  productName?: string | null;
  /** What an editor wrote for this page. Absent or null: nothing yet, and the page reads from its records. */
  text?: SecurityStoryCveText | null;
  /** What the exploited-flaws lists say, the most trusted first; empty when none lists it. */
  listings: SecurityStoryCveListing[];
  /** The published stories that cite it, as every story list orders them, one page. */
  stories: SecurityStorySummary[];
  /** How many published stories cite it (more than `stories` holds only past one page). */
  storyCount: number;
  /** The ids of those stories the next recap sends; empty on a host with no recap. */
  inRecap: string[];
  /** Its public record; null until it is read, or when it has none. */
  record: SecurityStoryCveRecord | null;
  /** Its EPSS; null when FIRST has not scored it. */
  epss: SecurityStoryCveEpss | null;
  /** Its NVD entry; null until it is read, or when NVD has none. */
  nvd: SecurityStoryCveNvd | null;
}

/** The document type a story is, in every registry (cards, routes, chat). */
export const SECURITY_STORY_DOCUMENT_TYPE = 'security_advisory';
