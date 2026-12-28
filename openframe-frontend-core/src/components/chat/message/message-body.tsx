import { approvalStatusOf, isToolPart, textOfParts } from '../../../chat-protocol/chat-message';
import {
  CHAT_INTERRUPTED_AFTER_RUN_NOTICE,
  CHAT_INTERRUPTED_NOTICE,
  saysStreamEnded,
} from '../../../chat-protocol/ui-chunks';
import { TerminalIcon } from '../../icons-v2-generated';
import { ActivityRow } from '../activity-row';
import { CHAT_MESSAGE_SEGMENTS_CLASS } from '../chat-message-layout';
import type { ChatMessageEnhancedProps } from '../types';
import { foldLabelOf } from '../utils/activity-layout';
import { holdsApprovalThatRan } from '../utils/tool-part-display';
import type { MessageBodyView } from './message-body.types';

/**
 * A stream cut before any text says so too: the notice is all that row has. Text of its own may say it already (a server
 * that writes the notice itself). An approval nobody knows the end of says the one thing to do itself, check before trying
 * again. Under an approval that ran the words after it were cut, and "ask again" would run it twice.
 */
function interruptedNoticeOf(
  parts: MessageBodyView['parts'],
  interrupted: MessageBodyProps['interrupted'],
): string | null {
  const skipNotice = !interrupted || interrupted === 'unknown' || saysStreamEnded(textOfParts(parts));
  if (skipNotice) return null;
  const hasUnknownOutcome = parts.some(part => isToolPart(part) && approvalStatusOf(part) === 'unknown');
  if (hasUnknownOutcome) return null;
  return interrupted === 'ran' || holdsApprovalThatRan(parts)
    ? CHAT_INTERRUPTED_AFTER_RUN_NOTICE
    : CHAT_INTERRUPTED_NOTICE;
}

interface MessageBodyProps extends Pick<ChatMessageEnhancedProps, 'interrupted'> {
  view: MessageBodyView;
}

/** The message's parts, in order. */
export function MessageBody({ view, interrupted }: MessageBodyProps) {
  const { parts, layout, renderPart } = view;
  const notice = interruptedNoticeOf(parts, interrupted);
  return (
    <div className={CHAT_MESSAGE_SEGMENTS_CLASS}>
      {parts.map((_part, index) => {
        if (layout.placed.has(index)) return null;
        const fold = layout.folds.get(index);
        if (!fold) return renderPart(index);
        return (
          <ActivityRow
            key={`fold-${index}`}
            label={foldLabelOf(fold)}
            icon={<TerminalIcon size={16} />}
            note={fold.failed > 0 ? `${fold.failed} failed` : undefined}
          >
            {fold.indexes.map(renderPart)}
          </ActivityRow>
        );
      })}
      {notice && <p className="text-ods-text-secondary text-h6">{notice}</p>}
    </div>
  );
}
