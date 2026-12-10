import type { SecurityStory } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { StickyActionBar } from '../../ui/sticky-action-bar';
import { SecurityStoryEmailStepsButton } from './security-story-email-steps-button';

/** The phone's bottom bar: the steps by email, a secondary like every story action. */
export function SecurityStoryPhoneActionBar({ story, visible }: { story: SecurityStory; visible: boolean }) {
  return (
    // Hidden, it is also invisible: parked under the fold, it would still be drawn in a full-page capture.
    <StickyActionBar visible={visible} className={cn('content-md:hidden', !visible && 'invisible')}>
      <SecurityStoryEmailStepsButton story={story} />
    </StickyActionBar>
  );
}
