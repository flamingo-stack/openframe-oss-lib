import { textWithCitationChips } from '../../../chat-protocol/citations';
import { cn } from '../../../utils/cn';
import { SimpleMarkdownRenderer } from '../../ui/markdown/simple-markdown-renderer';
import {
  CHAT_MESSAGE_TEXT_CLASS,
  CHAT_MESSAGE_USER_BUBBLE_CLASS,
  CHAT_MESSAGE_USER_ROW_CLASS,
} from '../chat-message-layout';
import { EmailMessageCard } from '../email-message-card';
import { ChatFileParts } from './file-parts';
import type { PartViewProps } from './message-body.types';

/**
 * The layout of Claude and ChatGPT: what the USER said is a bubble on the right; what anyone else says is plain text
 * across the thread's full width, with no bubble. Nothing takes a column, so every line gets the whole width.
 */
export function TextPartView({ part, index, view }: PartViewProps<'text'>) {
  const { parts, email, files, isUser, markdown } = view;
  // An email draws as one card, its envelope over its whole body, whatever the body holds.
  if (email) {
    if (index !== view.firstTextIndex) return null;
    const body = parts.flatMap(other => (other.type === 'text' ? [other.text] : [])).join('\n\n');
    return <EmailMessageCard email={email} body={body} self={isUser} />;
  }
  // Whitespace between two cards draws nothing, not an empty block with its gap.
  if (part.text.trim() === '') return null;
  const body = (
    <>
      <SimpleMarkdownRenderer
        content={isUser ? part.text : textWithCitationChips(part, view.citationNumbers)}
        textSize="compact"
        componentOverrides={markdown}
        additionalRemarkPlugins={view.linkRepeatedNames}
        // The engine's streaming path (atomic-block memoization, fence tail-completion, aria-live) is for the part being
        // written alone: the last one of a message still typing. Once it ends, the whole document is parsed once.
        streaming={view.isTyping && index === parts.length - 1}
      />
      {index === view.lastTextIndex && files.length > 0 && (
        <ChatFileParts files={files} componentOverrides={markdown} />
      )}
    </>
  );
  if (!isUser) return <div className={cn(CHAT_MESSAGE_TEXT_CLASS, 'text-ods-text-primary')}>{body}</div>;
  return (
    <div className={CHAT_MESSAGE_USER_ROW_CLASS}>
      <div className={CHAT_MESSAGE_USER_BUBBLE_CLASS}>{body}</div>
    </div>
  );
}
