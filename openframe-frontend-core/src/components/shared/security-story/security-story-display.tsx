'use client';

/**
 * The small pieces every OpenSec story surface draws the same way: the urgency chip (always with its word), the trend
 * chip, the date line and the people talking about a story. The card, the list and the detail page read them from
 * here, so a story reads alike wherever it is shown.
 */

import {
  SECURITY_STORY_TREND_LABELS,
  SECURITY_STORY_URGENCY_LABELS,
  type SecurityStorySummary,
  type SecurityStoryTrend,
  type SecurityStoryUrgency,
} from '../../../types/security-story';
import { formatDateShort } from '../../../utils/date-formatters';
import { XLogoIcon } from '../../icons-v2-generated/brand-logos/x-logo-icon';
import { AvatarStack } from '../../ui/avatar-stack';
import { Tag } from '../../ui/tag';

/** How each urgency is coloured: red only for what needs action today (colour is for the abnormal). */
const URGENCY_TAG_VARIANT: Record<SecurityStoryUrgency, 'error' | 'grey'> = {
  act_today: 'error',
  this_week: 'grey',
  watch: 'grey',
};

/** A rising story is the one trend worth a colour. */
const TREND_TAG_VARIANT: Record<SecurityStoryTrend, 'success' | 'outline'> = {
  rising: 'success',
  steady: 'outline',
  cooling: 'outline',
};

/** The urgency, always as its word (never colour alone). */
export function SecurityStoryUrgencyTag({ urgency }: { urgency: SecurityStoryUrgency }) {
  return <Tag size="compact" variant={URGENCY_TAG_VARIANT[urgency]} label={SECURITY_STORY_URGENCY_LABELS[urgency]} />;
}

export function SecurityStoryTrendTag({ trend }: { trend: SecurityStoryTrend }) {
  return <Tag size="compact" variant={TREND_TAG_VARIANT[trend]} label={SECURITY_STORY_TREND_LABELS[trend]} />;
}

/** A stored date as the stories print it ("Jul 20, 2025"); nothing for none. */
export function storyDate(value: string | null | undefined): string | null {
  return value ? formatDateShort(value) : null;
}

/** "@a, @b · 5 posts · 3 links": who is talking about a story, in one line. */
export function securityStoryVoicesLine(
  story: Pick<SecurityStorySummary, 'voices' | 'postCount' | 'linkCount'>,
): string {
  const handles = story.voices
    .slice(0, 2)
    .map(v => (v.handle ? `@${v.handle}` : v.name))
    .join(', ');
  const posts = `${story.postCount} ${story.postCount === 1 ? 'post' : 'posts'}`;
  const links = `${story.linkCount} ${story.linkCount === 1 ? 'link' : 'links'}`;
  return [handles, posts, links].filter(Boolean).join(' · ');
}

/** The faces of the people talking about a story, the X mark and the line. */
export function SecurityStoryVoices({
  story,
}: {
  story: Pick<SecurityStorySummary, 'voices' | 'postCount' | 'linkCount'>;
}) {
  return (
    <div className="flex flex-wrap items-center gap-[var(--spacing-system-xsf)] text-ods-text-muted text-h6">
      {story.voices.length > 0 && (
        <AvatarStack
          size="xs"
          max={4}
          label="Talking about it"
          people={story.voices.map((v, i) => ({ name: v.name, key: `${v.handle ?? v.name}-${i}` }))}
        />
      )}
      {story.postCount > 0 && <XLogoIcon size={14} color="var(--color-text-secondary)" aria-hidden="true" />}
      <span>{securityStoryVoicesLine(story)}</span>
    </div>
  );
}
