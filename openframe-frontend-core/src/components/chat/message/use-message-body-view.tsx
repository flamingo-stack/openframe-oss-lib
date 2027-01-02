import { useMemo } from 'react';

import { type ChatFilePart, emailEnvelopeOf, isSourcePart } from '../../../chat-protocol/chat-message';
import type { MessageCitations } from '../message-citations';
import type { ChatMessageEnhancedProps } from '../types';
import { activityLayoutOf } from '../utils/activity-layout';
import type { MessageAuthor } from './message-author';
import type { MessageBodyView } from './message-body.types';
import { MessagePart } from './message-part';
import { groupAskRuns, groupBatches } from './part-groups';
import { useLinkRepeatedNames } from './use-link-repeated-names';
import { useMessageMarkdown } from './use-message-markdown';
import { useRecordCards } from './use-record-cards';

/** A message's body as its parts are drawn from. */
export function useMessageBodyView(
  props: ChatMessageEnhancedProps,
  author: MessageAuthor,
  { sources, numbers }: MessageCitations,
): MessageBodyView {
  const { role, parts: allParts, isTyping = false, renderEntityCard, renderRecordChip, NavLinkAnchor } = props;
  // Source parts are not drawn in the body, and a source arriving mid-answer (a cited collection) must not shift an index
  // and remount every part after it. A system row's words are its name line.
  const parts = useMemo(
    () => (role === 'system' ? [] : allParts.filter(part => !isSourcePart(part))),
    [role, allParts],
  );
  const askRuns = useMemo(() => groupAskRuns(parts), [parts]);
  const batches = useMemo(() => groupBatches(parts), [parts]);
  const skipFolds = isTyping || props.approvalVariant === 'client';
  const layout = useMemo(() => activityLayoutOf(parts, skipFolds), [parts, skipFolds]);
  const email = useMemo(() => emailEnvelopeOf({ parts: allParts }), [allParts]);
  const recordCards = useRecordCards({ parts, sources, isHuman: author.isHuman, renderEntityCard });
  const markdown = useMessageMarkdown({ renderRecordChip, NavLinkAnchor });
  const linkRepeatedNames = useLinkRepeatedNames(parts, !author.isUser);

  const view: MessageBodyView = {
    parts,
    layout,
    askRuns,
    batches,
    recordCards,
    citationNumbers: numbers,
    markdown,
    linkRepeatedNames,
    files: parts.filter((part): part is ChatFilePart => part.type === 'file'),
    lastTextIndex: parts.reduce(
      (last, part, index) => (part.type === 'text' && part.text.trim() !== '' ? index : last),
      -1,
    ),
    firstTextIndex: parts.findIndex(part => part.type === 'text'),
    email,
    isUser: author.isUser,
    isTyping,
    actions: props.actions,
    approvalVariant: props.approvalVariant,
    assistantType: props.assistantType,
    displayApprovalTypes: props.displayApprovalTypes,
    timestamp: props.timestamp,
    renderPart: index => {
      const part = parts[index];
      // A plan keeps its own key: the reader's open steps stay open wherever its place in the message moves to.
      return <MessagePart key={part.type === 'data-playbook-steps' ? part.id : index} index={index} view={view} />;
    },
  };
  return view;
}
