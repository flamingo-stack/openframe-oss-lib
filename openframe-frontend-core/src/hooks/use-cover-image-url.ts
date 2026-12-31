'use client';

import { useMemo } from 'react';

import { useChatRuntime } from '../contexts/chat-runtime-context';
import { buildCoverImageUrl } from '../utils/cover-image';

/** THE hook for a record's generated cover: `buildCoverImageUrl` with the host's own `endpoints`. */
export interface UseCoverImageUrlArgs {
  /** The record's title: what the cover is of. The cover itself shows whose it is, not the title. */
  title: string | undefined | null;
  /** Whose name stands on it, when it is not the site's own. */
  siteName?: string;
  /** The host of that name's website, for its logo and colour. */
  domain?: string | null;
  /** `wide` (the default), or `square` for a small square slot. */
  aspect?: 'wide' | 'square';
  /** When `false`, returns `null` instead of a URL. */
  enabled?: boolean;
}

export function useCoverImageUrl({
  title,
  siteName = '',
  domain,
  aspect = 'wide',
  enabled = true,
}: UseCoverImageUrlArgs): string | null {
  const endpoints = useChatRuntime()?.endpoints;

  return useMemo(() => {
    if (!enabled || !title) return null;
    return buildCoverImageUrl(endpoints, title, { site: siteName || undefined, domain, aspect });
  }, [endpoints, title, siteName, domain, aspect, enabled]);
}
