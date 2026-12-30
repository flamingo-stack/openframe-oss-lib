'use client';

import { useMemo } from 'react';
import { useEndpointsRuntime } from '../../contexts/endpoints-runtime-context';
import { useSelfFetch } from '../../hooks/use-self-fetch';
import type { ContentRef } from '../../types/content-ref';
import { buildSuggestionUrl } from '../../utils/suggestion-url';

export interface RelatedRefsSource {
  /** Exactly these references, with no request (even when empty). */
  contentRefs?: ContentRef[];
  /** With `entityId`: the record whose suggestions are read from `{apiBaseUrl}/api/related-content`. */
  entityType?: string;
  entityId?: number | string;
  /** How many of each kind to ask for, but the record's own. Omitted: the server's default. */
  minResults?: number;
  /** How many of the record's own kind to ask for; that kind is listed first. */
  sameTypeMinResults?: number;
  /** Only these kinds. The server's own rules always win. An empty list: nothing is read or shown. */
  includeTypes?: string[];
  /** Not these kinds. The server leaves them out before it fills the others. */
  excludeTypes?: string[];
  /** The suggestions the server page already read: the first request is skipped. */
  initialItems?: ContentRef[];
  /** Prefix of the request, for an app that reaches the hub through its own proxy. Omitted: the host's own endpoint
   *  (`EndpointsRuntime.relatedContentUrl`), else this site's. */
  apiBaseUrl?: string;
}

const NONE: ContentRef[] = [];

/** The hub's path of related content. */
const RELATED_CONTENT_PATH = '/api/related-content';

/** Where related content is read, and the base a picture the hub answers as a path alone is read through. */
export function useRelatedContentEndpoint(apiBaseUrl?: string): { url: string; base: string } {
  const hostUrl = useEndpointsRuntime()?.relatedContentUrl;
  const url = apiBaseUrl === undefined && hostUrl ? hostUrl : `${apiBaseUrl ?? ''}${RELATED_CONTENT_PATH}`;
  return { url, base: url.endsWith(RELATED_CONTENT_PATH) ? url.slice(0, -RELATED_CONTENT_PATH.length) : '' };
}

/** The references of a related-content list: the ones given, or the ones suggested for a record. */
export function useRelatedRefs({
  contentRefs,
  entityType,
  entityId,
  minResults,
  sameTypeMinResults,
  includeTypes,
  excludeTypes = [],
  initialItems,
  apiBaseUrl,
}: RelatedRefsSource): { refs: ContentRef[]; isLoading: boolean } {
  const endpoint = useRelatedContentEndpoint(apiBaseUrl).url;
  const suggests = !contentRefs && !!entityType && !!entityId && includeTypes?.length !== 0;
  const url = suggests
    ? buildSuggestionUrl(endpoint, {
        entityType,
        entityId,
        count: minResults,
        extraParams: {
          sameTypeCount: sameTypeMinResults?.toString(),
          types: includeTypes?.join(','),
          excludeTypes: excludeTypes.join(','),
        },
      })
    : null;
  // One object for as long as the items are the same: a new one each render would be taken again and again.
  const initialData = useMemo(() => initialItems && { refs: initialItems }, [initialItems]);
  const { data, isLoading } = useSelfFetch<{ refs: ContentRef[] }>(url, { initialData });
  const refs = contentRefs ?? (suggests ? data?.refs : undefined) ?? NONE;
  return { refs: refs.filter(ref => !excludeTypes.includes(ref.type)), isLoading };
}
