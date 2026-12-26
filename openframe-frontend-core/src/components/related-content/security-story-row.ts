import {
  SECURITY_STORY_KINDS,
  SECURITY_STORY_URGENCIES,
  type SecurityStoryEditor,
  type SecurityStorySummary,
} from '../../types/security-story';
import { arrayOf, asRecord, numOrNull, str, stringList, strOrNull } from './row-reading';

/** The required fields a story card never reads: a fixed placeholder each, so the row type stays whole. */
const SECURITY_STORY_ROW_DEFAULTS = {
  trend: null,
  highlights: [],
  forYou: null,
  coverUrl: null,
  disruptionLevel: null,
  cveIds: [],
  voices: [],
  noLongerUpdated: false,
  withdrawn: false,
} satisfies Partial<SecurityStorySummary>;

/** The entries of a list that name someone (or something), each decoded. */
function namedEntries<T>(value: unknown, decode: (entry: Record<string, unknown>, name: string) => T): T[] {
  return arrayOf(value).flatMap(entry => {
    const record = asRecord(entry);
    const name = str(record, 'name');
    return name ? [decode(record, name)] : [];
  });
}

/** A security story as its list API answers it (`SecurityStorySummary`): what its card reads. */
export function decodeSecurityStoryRow(row: unknown): SecurityStorySummary {
  const record = asRecord(row);
  const logo = asRecord(record.softwareLogo);
  const logoUrl = str(logo, 'url');
  return {
    ...SECURITY_STORY_ROW_DEFAULTS,
    id: str(record, 'id'),
    slug: str(record, 'slug'),
    url: str(record, 'url'),
    title: str(record, 'title'),
    subtitle: strOrNull(record, 'subtitle'),
    // An unknown urgency reads as the calmest one, never as an alarm the row did not state.
    urgency: SECURITY_STORY_URGENCIES.find(urgency => urgency === record.urgency) ?? 'watch',
    kind: SECURITY_STORY_KINDS.find(kind => kind === record.kind) ?? 'weakness',
    fixLine: strOrNull(record, 'fixLine'),
    firstReportedAt: strOrNull(record, 'firstReportedAt'),
    publishedAt: strOrNull(record, 'publishedAt'),
    checkedAt: strOrNull(record, 'checkedAt'),
    softwareNames: stringList(record.softwareNames),
    softwareLogo: logoUrl ? { name: str(logo, 'name'), url: logoUrl } : null,
    postCount: numOrNull(record, 'postCount') ?? 0,
    linkCount: numOrNull(record, 'linkCount') ?? 0,
    sources: namedEntries(record.sources, (entry, name) => ({ name, avatarUrl: strOrNull(entry, 'avatarUrl') })),
    checkers: namedEntries(record.checkers, (entry, name): SecurityStoryEditor => ({
      name,
      avatarUrl: strOrNull(entry, 'avatarUrl'),
      href: strOrNull(entry, 'href'),
      jobTitle: strOrNull(entry, 'jobTitle'),
      editor: entry.editor === true,
    })),
  };
}
