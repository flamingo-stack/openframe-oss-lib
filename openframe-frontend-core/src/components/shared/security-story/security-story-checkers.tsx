'use client';

import { Fragment } from 'react';
import Link from '../../../embed-shims/next-link';
import type { SecurityStory, SecurityStoryEditor } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { QUIET_LINK_CLASS } from '../../../utils/security-story-copy';
import { safeHref } from '../../chat/utils/compact-card-classes';
import { CheckCircleIcon } from '../../icons-v2-generated/signs-and-symbols/check-circle-icon';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { AvatarStack } from '../../ui/avatar-stack';
import { useLoadingScope } from '../../ui/loading-scope';
import { P } from '../../ui/typography';
import { storyDate } from './security-story-figures';
import { StoryNamedLink } from './security-story-named-link';

/**
 * Who fact checked a story, shown the way publishers show a reviewer (Healthline's "Medically reviewed by" byline, NN/g
 * on bylines, schema.org `reviewedBy`): the words "Fact checked by", the reviewers' small photos, each name linked to
 * their page, a single reviewer's title after their name, the date it was last checked, and a link to how stories are
 * checked. A card has room for the mark only (`SecurityStoryCheckers`); a story's page states it in full under its
 * title (`SecurityStoryFactCheckByline`).
 */
export const FACT_CHECKED_BY = 'Fact checked by';

/** Faces shown before the "+N" circle: a story is checked by one to a few editors. */
const CHECKER_FACES = 3;

/** Each face's tooltip: the name, and the title when there is one. */
const facesOf = (checkers: readonly SecurityStoryEditor[]) =>
  checkers.map(c => ({ name: c.jobTitle ? `${c.name}, ${c.jobTitle}` : c.name, avatarUrl: c.avatarUrl }));

/**
 * A card's mark, at the end of the story's first line (`SecurityStoryMetaRow`): the check, then the reviewers' faces,
 * "Fact checked by" and their names in its accessible name and each face's tooltip. Nothing when the host names nobody;
 * while loading, the stack's own skeleton.
 */
export function SecurityStoryCheckers({
  checkers,
  loading: loadingProp,
  className,
}: {
  checkers?: readonly SecurityStoryEditor[];
  loading?: boolean;
  className?: string;
}) {
  const loading = useLoadingScope() || !!loadingProp;
  if (!loading && !checkers?.length) return null;
  return (
    <span className={cn('flex shrink-0 items-center gap-[var(--spacing-system-xxs)]', className)}>
      <CheckCircleIcon size={16} aria-hidden className="shrink-0 text-ods-success" />
      <AvatarStack
        people={facesOf(checkers ?? [])}
        max={CHECKER_FACES}
        size="xs"
        label={FACT_CHECKED_BY}
        loading={loading}
      />
    </span>
  );
}

/** "Ada", "Ada and Lin", "Ada, Lin and Sam": each name its own link. */
function Names({ checkers }: { checkers: readonly SecurityStoryEditor[] }) {
  return (
    <>
      {checkers.map((c, i) => (
        <Fragment key={`${c.name}-${i}`}>
          {i > 0 && (i === checkers.length - 1 ? ' and ' : ', ')}
          <StoryNamedLink name={c.name} url={c.href} />
        </Fragment>
      ))}
    </>
  );
}

/**
 * A story page's byline, under its title: the reviewers' photos, "Fact checked by" and their linked names (one
 * reviewer's title after the name), the date it was last checked, and the host's page on how stories are checked.
 * Nothing when the host names nobody; while loading, the photos' and the line's skeletons.
 */
export function SecurityStoryFactCheckByline({
  story,
  policyHref,
  loading: loadingProp,
}: {
  story?: Pick<SecurityStory, 'checkers' | 'checkedAt'>;
  /** The host's page on how stories are fact checked. */
  policyHref?: string;
  loading?: boolean;
}) {
  const loading = useLoadingScope() || !!loadingProp || !story;
  if (loading) {
    return (
      <div className="flex items-center gap-[var(--spacing-system-xsf)]">
        <AvatarStack people={[]} size="sm" max={1} loading />
        <TextLineSkeleton type="h6" className="w-72" />
      </div>
    );
  }
  const checkers = story.checkers ?? [];
  if (checkers.length === 0) return null;
  const only = checkers.length === 1 ? checkers[0] : null;
  const date = storyDate(story.checkedAt);
  const policy = safeHref(policyHref);
  return (
    <div className="flex min-w-0 items-center gap-[var(--spacing-system-xsf)]">
      <AvatarStack people={facesOf(checkers)} max={CHECKER_FACES} size="sm" label={FACT_CHECKED_BY} />
      <P size="h6" tone="secondary" className="min-w-0">
        {FACT_CHECKED_BY} <Names checkers={checkers} />
        {only?.jobTitle && `, ${only.jobTitle}`}
        {date && ` · ${date}`}
        {policy && (
          <>
            {' · '}
            <Link className={QUIET_LINK_CLASS} href={policy}>
              How we fact check
            </Link>
          </>
        )}
      </P>
    </div>
  );
}
