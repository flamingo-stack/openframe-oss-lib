'use client';

import type { ReactNode } from 'react';
import type { ContentRef } from '../../types/content-ref';
import type { Faq } from '../../types/faq';
import {
  RECORD_FAQ_COUNT,
  RECORD_RELATED_TYPES,
  RELATED_OTHER_TYPES_COUNT,
  RELATED_SAME_TYPE_COUNT,
} from '../../utils/record-suggestions';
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
  /** Fewer kinds than the page suggests (`RECORD_RELATED_TYPES`): the ones this site can show. Empty: none. */
  relatedTypes?: readonly string[];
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
  relatedTypes = RECORD_RELATED_TYPES[entityType],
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
          minResults={RELATED_OTHER_TYPES_COUNT}
          sameTypeMinResults={RELATED_SAME_TYPE_COUNT}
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
