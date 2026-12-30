import type { ComponentProps, ReactNode } from 'react';

import type {
  ChatAskPart,
  ChatEmailEnvelope,
  ChatFilePart,
  ChatPart,
  ChatToolPart,
} from '../../../chat-protocol/chat-message';
import type { SimpleMarkdownRenderer } from '../../ui/markdown/simple-markdown-renderer';
import type { MessageCitations } from '../message-citations';
import type { ChatMessageEnhancedProps } from '../types';
import type { ActivityLayout } from '../utils/activity-layout';
import type { MessageRecordCard } from './use-record-cards';

/** What the host gave a message that its parts are drawn with. */
type MessageSettings = Pick<
  ChatMessageEnhancedProps,
  'actions' | 'approvalVariant' | 'assistantType' | 'displayApprovalTypes' | 'timestamp'
>;

/** A message's body as its parts are drawn from: worked out once, read by each part. */
export interface MessageBodyView extends MessageSettings {
  /** The parts drawn in the body: every part but the sources. */
  parts: readonly ChatPart[];
  layout: ActivityLayout;
  askRuns: ReadonlyMap<number, ChatAskPart['data'][]>;
  batches: ReadonlyMap<number, ChatToolPart[]>;
  recordCards: ReadonlyMap<number, MessageRecordCard[]>;
  citationNumbers: MessageCitations['numbers'];
  markdown: ComponentProps<typeof SimpleMarkdownRenderer>['componentOverrides'];
  /** Links every other mention of a name the answer links. */
  linkRepeatedNames: ComponentProps<typeof SimpleMarkdownRenderer>['additionalRemarkPlugins'];
  files: ChatFilePart[];
  /** The last part with words to show, or -1. */
  lastTextIndex: number;
  firstTextIndex: number;
  /** An email (email-to-ticket) draws as one card: its envelope over the whole body, at the first text part. */
  email: ChatEmailEnvelope | undefined;
  /** The viewer's own words: a bubble. */
  isUser: boolean;
  isTyping: boolean;
  /** The part at a place, drawn: what a step or a fold holds. */
  renderPart: (index: number) => ReactNode;
}

export interface PartViewProps<T extends ChatPart['type']> {
  part: Extract<ChatPart, { type: T }>;
  index: number;
  view: MessageBodyView;
}
