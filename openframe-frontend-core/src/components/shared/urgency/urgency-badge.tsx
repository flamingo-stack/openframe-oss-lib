import { AlertTriangle, Clock, Eye } from 'lucide-react';
import type { ReactNode } from 'react';

import type { SecurityStoryUrgency } from '../../../types/security-story';
import { SECURITY_STORY_URGENCY_BADGE, SECURITY_STORY_URGENCY_LABELS } from '../../../utils/security-story-copy';
import { StatusBadge } from '../../ui/status-badge';

/** Each urgency's sign, beside its word: the badge never relies on colour alone. */
const URGENCY_ICON: Record<SecurityStoryUrgency, ReactNode> = {
  act_today: <AlertTriangle />,
  this_week: <Clock />,
  watch: <Eye />,
};

/**
 * THE urgency badge, everywhere an urgency is shown (a story's card and page, the desk's queue, the chat's card): always
 * its word and its sign: one filled badge at the caption step (`text-h5`), coloured by
 * `SECURITY_STORY_URGENCY_BADGE` (the soft red for Act today).
 */
export function UrgencyBadge({
  urgency,
  loading,
  staticText,
}: {
  urgency: SecurityStoryUrgency;
  loading?: boolean;
  /** The urgency is written copy (a legend), not read data: the badge stays real in a loading scope. */
  staticText?: boolean;
}) {
  return (
    <StatusBadge
      staticText={staticText}
      variant="card"
      colorScheme={SECURITY_STORY_URGENCY_BADGE[urgency]}
      text={SECURITY_STORY_URGENCY_LABELS[urgency]}
      icon={URGENCY_ICON[urgency]}
      loading={loading}
    />
  );
}
