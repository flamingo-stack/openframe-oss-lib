import { isRecord } from './wire-narrow';

/** A saved rule (Mingo Memory) an answer followed, as `Message.appliedMingoRules` answers it. */
export interface ChatAppliedRule {
  id: string;
  revisionId: string;
  text: string;
  scope: { kind: string; organizations: { id: string; name: string }[] };
}

export interface ChatAppliedSessionNote {
  id: string;
  revisionId: string;
  text: string;
}

/**
 * Memory used in an answer. With a stream marker the host can read the snapshots by message ID.
 * The saved row's last content sequence lets the live reducer apply a delayed chunk to the right answer.
 */
export interface ChatAppliedRulesPart {
  type: 'data-applied-rules';
  id: string;
  data: {
    messageId: string;
    lastChunkStreamSeq?: number;
    rules?: ChatAppliedRule[];
    sessionNotes?: ChatAppliedSessionNote[];
  };
}

export const MINGO_APPLIED_RULES_SELECTION = `
          appliedMingoRules {
            entry { id }
            revision { id text scope { kind organizations { id name } } }
          }`;

export const MINGO_APPLIED_SESSION_NOTES_SELECTION = `
          appliedMingoSessionNotes {
            entry { id }
            revision { id text }
          }`;

/** Uses the cited revision's text even when the entry has been edited. */
export function appliedRulesOf(raw: unknown): ChatAppliedRule[] {
  if (!Array.isArray(raw)) return [];
  return raw.filter(isRecord).flatMap(rule => {
    const { entry, revision } = rule;
    if (isRecord(entry) && isRecord(revision)) {
      return readRule(entry.id, revision.id, revision.text, revision.scope);
    }
    return readRule(rule.id, rule.revisionId, rule.text, rule.scope);
  });
}

export function appliedSessionNotesOf(raw: unknown): ChatAppliedSessionNote[] {
  if (!Array.isArray(raw)) return [];
  return raw.filter(isRecord).flatMap(({ entry, revision }) => {
    if (!isRecord(entry) || !isRecord(revision)) return [];
    const { id } = entry;
    const { id: revisionId, text } = revision;
    if (typeof id !== 'string' || typeof revisionId !== 'string' || typeof text !== 'string') return [];
    return [{ id, revisionId, text }];
  });
}

function readRule(id: unknown, revisionId: unknown, text: unknown, scope: unknown): ChatAppliedRule[] {
  if (typeof id !== 'string' || typeof revisionId !== 'string' || typeof text !== 'string') return [];
  if (!isRecord(scope) || typeof scope.kind !== 'string') return [];
  const organizations = Array.isArray(scope.organizations)
    ? scope.organizations
        .filter(isRecord)
        .flatMap(({ id: organizationId, name }) =>
          typeof organizationId === 'string' && typeof name === 'string' ? [{ id: organizationId, name }] : [],
        )
    : [];
  return [{ id, revisionId, text, scope: { kind: scope.kind, organizations } }];
}
