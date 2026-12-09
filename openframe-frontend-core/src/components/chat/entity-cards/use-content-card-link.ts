'use client';

/**
 * `useContentCardLink`: the anchor props of a content card that opens a record's page (a release, a story): the href
 * the host composes (`resolveContentHref` → `runtime.composeContentUrl`), its target and rel (`useEntityCardLink`), and
 * a click that hands an ordinary click to the host's in-app navigation (`executeNavigationImperative`) while a
 * modifier, middle or new-tab click stays the browser's (`isModifierClick`). The routing rules are those functions';
 * this hook only wires them, ONE copy for every list card.
 */

import type { MouseEvent } from 'react';

import { useChatRuntime } from '../../../contexts/chat-runtime-context';
import { resolveContentHref } from '../../../utils/content-href';
import { isModifierClick } from '../utils/chat-nav-resolution';
import { executeNavigationImperative } from '../utils/execute-navigation';
import { type EntityCardLinkProps, useEntityCardLink } from './use-entity-card-link';

export interface ContentCardLinkProps extends EntityCardLinkProps {
  href: string;
  onClick: (e: MouseEvent<HTMLAnchorElement>) => void;
}

export function useContentCardLink(args: Parameters<typeof resolveContentHref>[1]): ContentCardLinkProps {
  const runtime = useChatRuntime();
  const cta = resolveContentHref(runtime?.composeContentUrl, args);
  const { target, rel } = useEntityCardLink({ href: cta.href, targetPlatform: cta.targetPlatform });
  const onClick = (e: MouseEvent<HTMLAnchorElement>) => {
    if (e.defaultPrevented || isModifierClick(e) || target === '_blank') return;
    e.preventDefault();
    executeNavigationImperative({ runtime, href: cta.href, targetPlatform: cta.targetPlatform });
  };
  return { href: cta.href, target, rel, onClick };
}
