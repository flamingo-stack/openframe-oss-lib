'use client';

import Link from '../../embed-shims/next-link';
import type { EntityListItem } from '../../types/entity-list';
import { cn } from '../../utils/cn';
import { useContentCardLink } from '../chat/entity-cards/use-content-card-link';
import { safeHref } from '../chat/utils/compact-card-classes';
import { ENTITY_LIST_TITLE_CLASS } from './entity-list-layout';

/** A record's title, opening its page from anywhere on its row (the link is stretched over it). An address that is not a page's (`safeHref`) leaves the title as plain text. */
export function EntityListTitleLink({ item: { type, slug, url, title } }: { item: EntityListItem }) {
  // The record's own address, unless the host has a page for it.
  const link = useContentCardLink({ type, slug, url, basePath: url.slice(0, url.lastIndexOf('/')) });
  const href = safeHref(link.href);
  if (!href) return <span className={ENTITY_LIST_TITLE_CLASS}>{title}</span>;
  return (
    <Link
      {...link}
      href={href}
      className={cn(ENTITY_LIST_TITLE_CLASS, 'after:absolute after:inset-0 hover:text-ods-accent')}
    >
      {title}
    </Link>
  );
}
