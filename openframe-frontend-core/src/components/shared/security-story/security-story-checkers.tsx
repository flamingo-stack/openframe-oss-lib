'use client';

import { Fragment, useEffect, useState } from 'react';
import Link from '../../../embed-shims/next-link';
import type { SecurityStory, SecurityStoryEditor } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { HOW_WE_CHECK, INLINE_LINK_CLASS } from '../../../utils/security-story-copy';
import { safeHref } from '../../chat/utils/compact-card-classes';
import { CheckCircleIcon } from '../../icons-v2-generated/signs-and-symbols/check-circle-icon';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { NAV_FOCUS_CLASS } from '../../navigation/site-nav-link';
import { AvatarStack } from '../../ui/avatar-stack';
import { FloatingTooltip } from '../../ui/floating-tooltip';
import { useLoadingScope } from '../../ui/loading-scope';
import { P } from '../../ui/typography';
import { storyDate } from './security-story-figures';
import { StoryPersonLink } from './security-story-person-link';

/**
 * Who edited and who fact checked a story, shown the way publishers show an editor and a reviewer (Healthline's
 * "Medically reviewed by" byline, NN/g on bylines, schema.org `author` and `reviewedBy`): "Edited by" and the editor,
 * then "Fact checked by" and anyone else who checked it, their small photos, each name linked to their page, a single
 * person's title after their name, the date it was last checked, and a link to how stories are checked. A card has room
 * for the mark only (`SecurityStoryCheckers`); a story's page states it in full under its title (`SecurityStoryByline`).
 */
const EDITED_BY = 'Edited by';
const FACT_CHECKED_BY = 'Fact checked by';

/** The byline's two groups, each with its words; a group nobody is in is left out. */
const bylineGroups = (people: readonly SecurityStoryEditor[]) =>
  [
    { label: EDITED_BY, people: people.filter(p => p.editor) },
    { label: FACT_CHECKED_BY, people: people.filter(p => !p.editor) },
  ].filter(group => group.people.length > 0);

/** What the people in one row of faces did: "Edited by", "Fact checked by", or both. */
const facesLabel = (people: readonly SecurityStoryEditor[]) => {
  const groups = bylineGroups(people);
  return groups.length > 1 ? 'Edited and fact checked by' : (groups[0]?.label ?? FACT_CHECKED_BY);
};

/** Faces shown before the "+N" circle: a story is checked by one to a few editors. */
const CHECKER_FACES = 3;

/** Each face's tooltip: the name, and the title when there is one. */
const facesOf = (checkers: readonly SecurityStoryEditor[]) =>
  checkers.map(c => ({ name: c.jobTitle ? `${c.name}, ${c.jobTitle}` : c.name, avatarUrl: c.avatarUrl }));

/** What the mark on a card means, said before the names: in its tooltip and in its accessible name. */
const checkedByLabel = (checkers: readonly SecurityStoryEditor[]) =>
  checkers.length > 1 ? 'Checked by OpenSec editors' : 'Checked by an OpenSec editor';

/**
 * Whether the link or button around an element holds the keyboard's focus. The mark sits inside a card that is one
 * link: it cannot be a stop of its own there, so a keyboard reader sees its tooltip while the card is focused.
 */
function useAroundFocused(element: HTMLElement | null): [boolean, (focused: boolean) => void] {
  const [focused, setFocused] = useState(false);
  useEffect(() => {
    const around = element?.closest<HTMLElement>('a[href], button');
    if (!around) return undefined;
    const onFocus = () => setFocused(around.matches(':focus-visible'));
    const onBlur = () => setFocused(false);
    around.addEventListener('focus', onFocus);
    around.addEventListener('blur', onBlur);
    return () => {
      around.removeEventListener('focus', onFocus);
      around.removeEventListener('blur', onBlur);
    };
  }, [element]);
  return [focused, setFocused];
}

/**
 * A card's mark, at the end of the story's foot: the check, then the people's faces, and ONE tooltip over both that says
 * what they mean and names everyone ("Checked by an OpenSec editor: Ada"), which is also the mark's accessible name.
 * Nothing when the host names nobody; while loading, the stack's own skeleton.
 */
export function SecurityStoryCheckers({
  checkers,
  loading: loadingProp,
  standalone = false,
  className,
}: {
  checkers?: readonly SecurityStoryEditor[];
  loading?: boolean;
  /** The card around it is not one link (the home stage's): the mark is then a keyboard stop of its own. */
  standalone?: boolean;
  className?: string;
}) {
  const loading = useLoadingScope() || !!loadingProp;
  const [mark, setMark] = useState<HTMLElement | null>(null);
  const [aroundFocused, setAroundFocused] = useAroundFocused(mark);
  if (!loading && !checkers?.length) return null;
  const people = (checkers ?? []).map(({ name, avatarUrl }) => ({ name, avatarUrl }));
  const label = checkedByLabel(checkers ?? []);
  return (
    <span className={cn('flex shrink-0', className)}>
      <FloatingTooltip
        as="span"
        side="top"
        mouseOnly
        disabled={loading}
        open={aroundFocused || undefined}
        onOpenChange={open => !open && setAroundFocused(false)}
        content={`${label}:\n${people.map(p => p.name).join(', ')}`}
        triggerClassName="flex"
      >
        <span
          ref={setMark}
          tabIndex={standalone && !loading ? 0 : undefined}
          className={cn('flex items-center gap-[var(--spacing-system-xxs)] rounded-full', NAV_FOCUS_CLASS)}
        >
          <CheckCircleIcon size={16} aria-hidden className="shrink-0 text-ods-success" />
          <AvatarStack
            people={people}
            max={CHECKER_FACES}
            size="xs"
            label={label}
            faceTooltips={false}
            loading={loading}
          />
        </span>
      </FloatingTooltip>
    </span>
  );
}

/** "Ada", "Ada and Lin", "Ada, Lin and Sam": each name its own link. */
function Names({ people }: { people: readonly SecurityStoryEditor[] }) {
  return (
    <>
      {people.map((c, i) => (
        <Fragment key={`${c.name}-${i}`}>
          {i > 0 && (i === people.length - 1 ? ' and ' : ', ')}
          <StoryPersonLink person={c} />
        </Fragment>
      ))}
    </>
  );
}

/**
 * The byline wraps on a phone, 12px words on 16px lines, where a link's usual underline (4px down) touches the line
 * under it: here it sits closer to its words.
 */
const BYLINE_TEXT_CLASS = 'min-w-0 [&_a]:underline-offset-2';

/**
 * A story page's byline, under its title: the people's photos, "Edited by" and the editor, "Fact checked by" and the
 * others (a single person's title after the name), the date it was last checked, and the host's page on how stories are
 * checked.
 * Nothing when the host names nobody; while loading, the photos' and the line's skeletons.
 */
export function SecurityStoryByline({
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
      <AvatarStack people={facesOf(checkers)} max={CHECKER_FACES} size="sm" label={facesLabel(checkers)} />
      <P size="h6" tone="secondary" className={BYLINE_TEXT_CLASS}>
        {bylineGroups(checkers).map(({ label, people }, i) => (
          <Fragment key={label}>
            {i > 0 && ' · '}
            {label} <Names people={people} />
          </Fragment>
        ))}
        {only?.jobTitle && `, ${only.jobTitle}`}
        {date && `, on ${date}`}.
        {policy && (
          <>
            {' '}
            <Link className={cn(INLINE_LINK_CLASS, 'whitespace-nowrap')} href={policy}>
              {HOW_WE_CHECK}
            </Link>
          </>
        )}
      </P>
    </div>
  );
}
