import type { ComponentProps } from 'react';

import type { ChatFilePart } from '../../../chat-protocol/chat-message';
import { useChatRuntime } from '../../../contexts/chat-runtime-context';
import { SimpleMarkdownRenderer } from '../../ui/markdown/simple-markdown-renderer';
import { chatFilePartMarkdown } from '../utils/chat-attachment-markdown';

/** What a user attached, inside their bubble: the same two forms a bubble has always shown. */
export function ChatFileParts({
  files,
  componentOverrides,
}: {
  files: ChatFilePart[];
  componentOverrides: ComponentProps<typeof SimpleMarkdownRenderer>['componentOverrides'];
}) {
  const viewUrlPrefix = useChatRuntime()?.endpoints.attachmentViewUrlPrefix;
  return (
    <SimpleMarkdownRenderer
      content={files.map(file => chatFilePartMarkdown(file, viewUrlPrefix)).join('\n\n')}
      textSize="compact"
      componentOverrides={componentOverrides}
    />
  );
}
