import type { ReactNode } from 'react';

import { cn } from '../../../utils/cn';
import { AgentMark } from '../../agent-mark';
import { SquareAvatar } from '../../ui/square-avatar';
import { CHAT_MESSAGE_FACE_PX } from '../chat-message-layout';
import type { ChatMessageEnhancedProps } from '../types';

const FACE_BOX = 'h-5 w-5 flex-shrink-0';

interface MessageFaceProps extends Pick<ChatMessageEnhancedProps, 'avatar' | 'assistantIcon' | 'assistantType'> {
  isHuman: boolean;
  displayName: string;
}

/** Who speaks, as a face. An agent with no picture shows its packaged mark, never initials. */
export function MessageFace({
  isHuman,
  displayName,
  avatar,
  assistantIcon,
  assistantType,
}: MessageFaceProps): ReactNode {
  const showAssistantIcon = !isHuman && !avatar && assistantIcon;
  if (showAssistantIcon) {
    return (
      <span title={displayName} className={cn('flex items-center justify-center', FACE_BOX)}>
        {assistantIcon}
      </span>
    );
  }
  const showAgentMark = !isHuman && !avatar && assistantType;
  if (showAgentMark) {
    return (
      <span role="img" aria-label={displayName} title={displayName} className={cn('inline-flex', FACE_BOX)}>
        <AgentMark agent={assistantType} className="h-full w-full rounded-full" />
      </span>
    );
  }
  return (
    <span title={displayName} className="inline-flex flex-shrink-0">
      <SquareAvatar
        src={avatar || undefined}
        alt={displayName}
        fallback={displayName}
        variant="round"
        size="xs"
        sizePx={CHAT_MESSAGE_FACE_PX}
        initialsClassName="text-ods-text-secondary text-badge"
      />
    </span>
  );
}
