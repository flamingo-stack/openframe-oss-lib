import { cn } from '../../../utils/cn';
import { CHAT_MESSAGE_HEADER_CLASS } from '../chat-message-layout';
import type { ChatMessageEnhancedProps } from '../types';
import type { MessageAuthor } from './message-author';
import { MessageFace } from './message-face';

interface MessageHeaderProps extends Pick<ChatMessageEnhancedProps, 'avatar' | 'assistantIcon' | 'assistantType'> {
  author: MessageAuthor;
  showAvatar: boolean;
  /** The line beside a written name: when it was sent, and the playbook it started. */
  sentAt: string;
  /** The line names a playbook, so it may be long. */
  sentAtMayCut: boolean;
}

/**
 * Who is speaking, on a short line above the message (on the right for the user): a FACE on every turn, never beside the
 * message, because a face in the row indents every line of it by its width, and a name where one is written.
 */
export function MessageHeader({ author, showAvatar, sentAt, sentAtMayCut, ...face }: MessageHeaderProps) {
  const { isUser, isHuman, isSystem, displayName, showName, showSelfName } = author;
  const hasFace = showAvatar && !isSystem;
  const emptyHeader = !hasFace && !showName && !showSelfName;
  if (emptyHeader) return null;
  const nameLabel = <span className="min-w-0 truncate text-ods-open-yellow text-h6">{displayName}</span>;
  return (
    <div className={cn(CHAT_MESSAGE_HEADER_CLASS, isUser && 'justify-end')}>
      {showSelfName && nameLabel}
      {hasFace && <MessageFace isHuman={isHuman} displayName={displayName} {...face} />}
      {showName && nameLabel}
      {showName && sentAt && (
        <span
          className={cn(
            'ml-auto text-ods-text-secondary text-h6',
            sentAtMayCut ? 'min-w-0 truncate' : 'shrink-0 whitespace-nowrap',
          )}
        >
          {sentAt}
        </span>
      )}
    </div>
  );
}
