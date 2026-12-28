import { CHAT_MESSAGE_USER_BUBBLE_CLASS, CHAT_MESSAGE_USER_ROW_CLASS } from '../chat-message-layout';
import { ChatFileParts } from './file-parts';
import type { PartViewProps } from './message-body.types';

/** Attachments stand in the bubble of the text beside them. A message of attachments alone has a bubble of its own. */
export function FilePartView({ part, view: { files, lastTextIndex, markdown } }: PartViewProps<'file'>) {
  const drawnWithAnotherPart = lastTextIndex !== -1 || part !== files[0];
  if (drawnWithAnotherPart) return null;
  return (
    <div className={CHAT_MESSAGE_USER_ROW_CLASS}>
      <div className={CHAT_MESSAGE_USER_BUBBLE_CLASS}>
        <ChatFileParts files={files} componentOverrides={markdown} />
      </div>
    </div>
  );
}
