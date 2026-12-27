import { approvalStatusOf, isToolPart, textOfParts } from '../../../chat-protocol/chat-message';
import {
  CHAT_INTERRUPTED_AFTER_RUN_NOTICE,
  CHAT_INTERRUPTED_NOTICE,
  saysStreamEnded,
} from '../../../chat-protocol/ui-chunks';
import { TerminalIcon } from '../../icons-v2-generated';
import { ActivityRow } from '../activity-row';
import { CHAT_MESSAGE_SEGMENTS_CLASS } from '../chat-message-layout';
import { ToolExecutionDisplay } from '../tool-execution-display';
import type { ChatMessageEnhancedProps } from '../types';
import { foldLabelOf } from '../utils/activity-layout';
import { holdsApprovalThatRan, progressExecutionDataOf } from '../utils/tool-part-display';
import type { MessageBodyView } from './message-body.types';

/**
 * A stream cut before any text says so too: the notice is all that row has. Text of its own may say it already (a server
 * that writes the notice itself). An approval nobody knows the end of says the one thing to do itself, check before trying
 * again. Under an approval that ran the words after it were cut, and "ask again" would run it twice.
 */
function interruptedNoticeOf(parts: MessageBodyView['parts']): string | null {
  if (saysStreamEnded(textOfParts(parts))) return null;
  if (parts.some(part => isToolPart(part) && approvalStatusOf(part) === 'unknown')) return null;
  return holdsApprovalThatRan(parts) ? CHAT_INTERRUPTED_AFTER_RUN_NOTICE : CHAT_INTERRUPTED_NOTICE;
}

interface MessageBodyProps extends Pick<ChatMessageEnhancedProps, 'progress' | 'interrupted'> {
  view: MessageBodyView;
}

/** The message's parts, in order, under the turn's stage rows. */
export function MessageBody({ view, progress, interrupted }: MessageBodyProps) {
  const { parts, layout, renderPart } = view;
  const notice = interrupted ? interruptedNoticeOf(parts) : null;
  return (
    <div className={CHAT_MESSAGE_SEGMENTS_CLASS}>
      {progress?.map(row => (
        <ToolExecutionDisplay
          key={row.id}
          message={progressExecutionDataOf(row)}
          assistantType={view.assistantType}
          variant={view.approvalVariant}
        />
      ))}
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
