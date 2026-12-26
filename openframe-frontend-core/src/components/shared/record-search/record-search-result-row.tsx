'use client';

/**
 * Single row in the `<SearchInput>` dropdown — the standard layout
 * used by every search surface (company-hub data-room
 * search bar, onboarding-guide catalog search, …). Single source of
 * truth for the row appearance so search dropdowns are visually
 * identical everywhere.
 *
 * Resolves the source icon via the same `resolveSourceIcon()`
 * registry the inline chat-card refs use, so a row pointing at e.g.
 * an onboarding-guide surfaces the SAME `<GraduationCap>` glyph the
 * chat card surfaces — no cross-surface drift.
 */

import { parseRecordHref } from '../../../chat-protocol/record-link';
import { defaultTableIdForDocumentType } from '../../../utils/source-icons';
import { resolveSourceIcon } from '../../chat/utils/source-row-cta';
import { formatRelativePath } from './format-relative-path';

/**
 * Minimal result shape this row renders. Compatible with any
 * search hook whose result type exposes `{ title?, path?,
 * metadata? }`. The two hub consumers (onboarding-guide catalog,
 * data-room sidebar) both satisfy this shape via their
 * `useRecordSearch` hook result.
 */
export interface RecordSearchResultRowEntry {
  title?: string;
  path?: string;
  metadata?: Record<string, unknown>;
}

export interface RecordSearchResultRowProps {
  result: RecordSearchResultRowEntry;
  isHighlighted: boolean;
}

export function RecordSearchResultRow({ result, isHighlighted }: RecordSearchResultRowProps) {
  const docType = parseRecordHref(result.metadata?.sourceId)?.type;
  const { Icon: SourceIcon, label: iconLabel } = resolveSourceIcon({
    sourceRepo: docType ? defaultTableIdForDocumentType(docType) : null,
    documentType: docType,
  });
  const isGroup = result.metadata?.isGroup as boolean | undefined;

  return (
    <div className="flex w-full min-w-0 items-center gap-3">
      <span className="flex-shrink-0 text-ods-text-secondary" title={iconLabel}>
        <SourceIcon className="size-4" />
      </span>
      <div className="min-w-0 flex-1">
        <div className={`truncate text-h6 ${isHighlighted ? 'text-ods-accent' : 'text-ods-text-primary'}`}>
          {result.title || result.path}
        </div>
        {!isGroup && result.path?.includes('/') && (
          <div className="mt-0.5 truncate text-ods-text-secondary text-h6">{formatRelativePath(result.path)}</div>
        )}
      </div>
    </div>
  );
}
