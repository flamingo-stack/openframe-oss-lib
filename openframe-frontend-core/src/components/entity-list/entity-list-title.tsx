'use client';

import Link from '../../embed-shims/next-link';
import { TEXT_LINES_MIN } from '../../styles/component-sizes';
import type { EntityListItem } from '../../types/entity-list';
import { cn } from '../../utils/cn';
import { useContentCardLink } from '../chat/entity-cards/use-content-card-link';
import { safeHref } from '../chat/utils/compact-card-classes';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { useLoadingScope } from '../ui/loading-scope';

/** A title keeps its room (two lines on a phone, one from `content-md`), so every page of the list is one height. */
const TITLE_CLASS = cn(
  TEXT_LINES_MIN[2],
  'line-clamp-2 min-w-0 text-ods-text-primary transition-colors text-h4 content-md:line-clamp-1 content-md:min-h-[1lh]',
);

export interface EntityListTitleProps {
  /** Omitted: a blank title, with its room. */
  item?: EntityListItem;
  loading?: boolean;
}

/** A record's title, opening its page from anywhere on its row. */
export function EntityListTitle({ item, loading: loadingProp }: EntityListTitleProps) {
  const loading = useLoadingScope() || !!loadingProp;
  if (loading) {
    return (
      <span className={cn(TITLE_CLASS, 'w-full content-md:w-1/2')}>
        <TextLineSkeleton type="inherit" as="span" className="w-full" />
      </span>
    );
  }
  return item ? <TitleLink item={item} /> : <span className={TITLE_CLASS} />;
}

/** The link is stretched over the row. An address that is not a page's (`safeHref`) leaves the title as plain text. */
function TitleLink({ item: { type, slug, url, title } }: { item: EntityListItem }) {
  // The record's own address, unless the host has a page for it.
  const link = useContentCardLink({ type, slug, url, basePath: url.slice(0, url.lastIndexOf('/')) });
  const href = safeHref(link.href);
  if (!href) return <span className={TITLE_CLASS}>{title}</span>;
  return (
    <Link {...link} href={href} className={cn(TITLE_CLASS, 'after:absolute after:inset-0 hover:text-ods-accent')}>
      {title}
    </Link>
  );
}
