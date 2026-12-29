'use client';

import type { ReactNode } from 'react';
import type { ContentRef } from '../../types/content-ref';
import type { Faq } from '../../types/faq';
import { RECORD_FAQ_COUNT, RELATED_OTHER_TYPES_COUNT, RELATED_SAME_TYPE_COUNT } from '../../utils/record-suggestions';
import { FaqSection, type FaqSkeletonShape } from '../faq/faq-section';
import { useLoadingScope } from '../ui/loading-scope';
import { RelatedContentSection } from './related-content-section';

/** The FAQ while it is read: one group of the count asked for. Which categories they fall into is the data's. */
const FAQ_SKELETON: FaqSkeletonShape = [{ rows: RECORD_FAQ_COUNT }];

/** The two sections, 48px apart at every width. */
const SECTIONS_CLASS = 'flex flex-col gap-[calc(2*var(--spacing-system-lf))]';

/** What a loading state is handed, so that it reads nothing. Stable, so no section sees a new value. */
const NO_REFS: ContentRef[] = [];
const NO_FAQS: Faq[] = [];

export interface RecordSuggestionsProps {
  entityType: string;
  entityId: number | string;
  /** The kinds of related content. Omitted: every kind the server suggests. Empty: no related content. */
  relatedTypes?: readonly string[];
  /** How many records of every kind but the page's own. */
  relatedCount?: number;
  /** How many records of the page's own kind. */
  relatedSameTypeCount?: number;
  /** What the host's server already read: nothing is requested then. */
  initialRefs?: ContentRef[];
  initialFaqs?: Faq[];
  /** Keep the related section, with its title, when there is nothing to list. */
  showRelatedWhenEmpty?: boolean;
  className?: string;
  /** Drawn last, such as the page's structured data. */
  children?: ReactNode;
}

/** The end of a record's page: its related content, then its FAQ with the card that asks the assistant. */
export function RecordSuggestions({
  entityType,
  entityId,
  relatedTypes,
  relatedCount = RELATED_OTHER_TYPES_COUNT,
  relatedSameTypeCount = RELATED_SAME_TYPE_COUNT,
  initialRefs,
  initialFaqs,
  showRelatedWhenEmpty,
  className = SECTIONS_CLASS,
  children,
}: RecordSuggestionsProps) {
  const loading = useLoadingScope();
  return (
    <div className={className}>
      {relatedTypes?.length !== 0 && (
        <RelatedContentSection
          entityType={entityType}
          entityId={entityId}
          minResults={relatedCount}
          sameTypeMinResults={relatedSameTypeCount}
          includeTypes={relatedTypes && [...relatedTypes]}
          initialItems={loading ? NO_REFS : initialRefs}
          showWhenEmpty={showRelatedWhenEmpty}
        />
      )}
      <FaqSection
        entityType={entityType}
        entityId={entityId}
        minResults={RECORD_FAQ_COUNT}
        initialFaqs={loading ? NO_FAQS : initialFaqs}
        skeletonShape={FAQ_SKELETON}
      />
      {children}
    </div>
  );
}
