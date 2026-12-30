import { cn } from '../../utils/cn';
import { DotsLoaderIcon } from '../icons-v2-generated';
import { CHAT_MESSAGE_LIST_CONTENT_PADDING_CLASS } from './chat-message-layout';

interface WorkingLineProps {
  /** A turn is at work. */
  isTyping: boolean;
  /** Nothing the turn has drawn says so itself. */
  shown: boolean;
  /** What the turn is doing, when the host or the turn's own stages say. */
  text?: string;
  fullWidth: boolean;
  contentClassName?: string;
}

/**
 * The thread's working line, under its scroller so it stays put while the answer grows. Its room is kept for the whole
 * turn, whether or not it speaks: a tool at work says so itself, and taking the line away for each one dropped the thread
 * and pushed it back up. The room closes once the turn has ended.
 */
export function WorkingLine({ isTyping, shown, text, fullWidth, contentClassName }: WorkingLineProps) {
  return (
    <div
      data-testid="working-line-room"
      className={cn(
        'grid shrink-0',
        isTyping
          ? 'grid-rows-[1fr]'
          : 'grid-rows-[0fr] transition-[grid-template-rows] duration-200 motion-reduce:transition-none',
      )}
    >
      <div className="min-h-0 overflow-hidden">
        <div
          className={cn(
            'flex w-full py-[var(--spacing-system-xs)]',
            !fullWidth && 'mx-auto max-w-ods-content-narrow',
            contentClassName ?? CHAT_MESSAGE_LIST_CONTENT_PADDING_CLASS,
          )}
        >
          <div className="flex h-6 min-w-0 items-center">
            {shown && (
              <div
                className="flex min-w-0 items-center gap-[var(--spacing-system-xxs)] text-ods-text-muted"
                role="status"
                aria-live="polite"
              >
                <DotsLoaderIcon className="h-6 w-6 shrink-0" />
                {/* With nothing to say, the dots alone: a word that says nothing is only read out. One line, updated in
                  place. */}
                <span className={text ? 'min-w-0 truncate text-h6' : 'sr-only'} aria-atomic="true">
                  {text ?? 'Working on the answer'}
                </span>
              </div>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
