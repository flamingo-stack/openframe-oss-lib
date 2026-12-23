import { BackButton } from '../../layout/back-button';
import { LoadError } from '../../ui/error-state';
import {
  securityStoryBackHref,
  securityStoryBackLabel,
  type SecurityStoryBackButton,
} from './security-story-host-facts';

/**
 * A story's or a CVE's page whose request failed: the way back and a retry. Not the "not found" state, which tells the
 * reader the page does not exist and is only for the server's own 404.
 */
export function SecurityStoryLoadError({
  message,
  onRetry,
  backButton,
}: {
  message: string;
  onRetry: () => void;
  backButton?: SecurityStoryBackButton;
}) {
  return (
    <div className="flex flex-col gap-[var(--spacing-system-l)]">
      {backButton !== false && (
        <BackButton label={securityStoryBackLabel(backButton)} href={securityStoryBackHref(backButton)} historyBack />
      )}
      <LoadError message={message} onRetry={onRetry} />
    </div>
  );
}
