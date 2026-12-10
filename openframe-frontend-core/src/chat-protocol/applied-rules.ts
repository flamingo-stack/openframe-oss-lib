/**
 * The saved rules (Mingo Memory) an OpenFrame answer followed: `Message.appliedMingoRules` in the history, asked for
 * only with `appliedRules` on (a backend without Mingo Memory refuses the field and with it the whole history).
 */

import type { ChatAppliedRule } from './chat-message';
import { isRecord } from './wire-narrow';

/** The selection on a history message node. */
export const MINGO_APPLIED_RULES_SELECTION = `
          appliedMingoRules {
            id
            revisionId
            text
            scope {
              kind
              organizationIds
              organizationName
            }
          }`;

/** The rules a message followed, from unvalidated wire data; a malformed entry is left out. */
export function appliedRulesOf(raw: unknown): ChatAppliedRule[] {
  if (!Array.isArray(raw)) return [];
  return raw.filter(isRecord).flatMap(rule => {
    const { id, revisionId, text, scope } = rule;
    if (typeof id !== 'string' || typeof revisionId !== 'string' || typeof text !== 'string') return [];
    if (!isRecord(scope) || typeof scope.kind !== 'string') return [];
    const organizationIds = Array.isArray(scope.organizationIds)
      ? scope.organizationIds.filter((value): value is string => typeof value === 'string')
      : [];
    const organizationName = typeof scope.organizationName === 'string' ? scope.organizationName : null;
    return [{ id, revisionId, text, scope: { kind: scope.kind, organizationIds, organizationName } }];
  });
}
