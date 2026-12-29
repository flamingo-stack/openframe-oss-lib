'use client';

import { useEndpointsRuntime } from '../../contexts/endpoints-runtime-context';
import { SHARED_RECORD_RELATED_TYPES, type SharedRecordType } from '../../utils/record-suggestions';
import { RecordSuggestions } from './record-suggestions';

/**
 * `RecordSuggestions` drawn by a record page of the library itself (a guide, a release, a security story), as `SharedPageFaq` is
 * by a list page: only where the host names its endpoints (`relatedContentUrl`, `faqsUrl`), and no page passes
 * anything. A host that fills the page's slot itself (the hub, which reads them on its server) names none.
 */
export function SharedRecordSuggestions({ type, id }: { type: SharedRecordType; id: number | string }) {
  const endpoints = useEndpointsRuntime();
  if (!endpoints?.relatedContentUrl || !endpoints.faqsUrl) return null;
  return <RecordSuggestions entityType={type} entityId={id} relatedTypes={SHARED_RECORD_RELATED_TYPES[type]} />;
}
