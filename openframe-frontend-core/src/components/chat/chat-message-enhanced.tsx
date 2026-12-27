'use client';

import { forwardRef, memo, useMemo } from 'react';

import { openFrameTicketFilesText } from '../../chat-protocol/openframe-ticket-files';
import { recordLinksInParts } from '../../chat-protocol/record-link';
import { cn } from '../../utils/cn';
import { isToday } from '../../utils/date-utils';
import { formatDate, formatTime } from '../../utils/format-date';
import { StatusBadge } from '../ui/status-badge';
import { ChatContextChipStrip } from './chat-context-picker';
import { CHAT_MESSAGE_ROW_PADDING_CLASS, CHAT_MESSAGE_STACK_CLASS } from './chat-message-layout';
import { MessageCitationsProvider, useMessageCitations } from './message-citations';
import { messageAuthorOf } from './message/message-author';
import { MessageBody } from './message/message-body';
import { MessageHeader } from './message/message-header';
import { isSameMessage } from './message/same-message';
import { useMessageBodyView } from './message/use-message-body-view';
import { OpenFrameMessageAttachments } from './openframe-message-attachments';
import { SystemEventMessage } from './system-event-message';
import type { ChatMessageEnhancedProps } from './types';
import { commandWithoutRecord } from './utils/command-record';

/** Timestamp label: today's messages show time only ("2:47 PM"),
 *  older messages prepend a locale-formatted date ("05/05/2026 2:47 PM"
 *  in en-US, "05.05.2026 14:47" in european locales). */
function formatMessageTimestamp(timestamp: Date): string {
  const time = formatTime(timestamp);
  return isToday(timestamp) ? time : `${formatDate(timestamp)} ${time}`;
}

const ChatMessageEnhanced = forwardRef<HTMLDivElement, ChatMessageEnhancedProps>((props, ref) => {
  const {
    className,
    role: _role,
    parts,
    name,
    avatar,
    isTyping: _isTyping,
    timestamp,
    showAvatar = true,
    assistantType,
    approvalVariant,
    authorType: _authorType,
    selfAuthorType: _selfAuthorType,
    nameEveryTurn: _nameEveryTurn,
    assistantIcon,
    contextItems,
    resolveContextIcon,
    renderContextItem,
    renderRecordChip: _renderRecordChip,
    renderEntityCard: _renderEntityCard,
    actions: _actions,
    displayApprovalTypes: _displayApprovalTypes,
    progress,
    interrupted,
    NavLinkAnchor: _NavLinkAnchor,
    openframeAttachments,
    onOpenAttachment,
    resolveAttachmentPreview,
    openframeTicketFiles,
    playbookCommand,
    ...rest
  } = props;
  const author = messageAuthorOf(props);
  const { isUser, isSystem, showName } = author;
  const citations = useMessageCitations(parts);
  const view = useMessageBodyView(props, author, citations);

  // The strip shows only the context NOT already drawn inline, as a record the body links (a `+`-added item).
  const stripContextItems = useMemo(() => {
    const inline = new Set(recordLinksInParts(view.parts).map(record => record.id));
    return inline.size > 0 && contextItems ? contextItems.filter(item => !inline.has(item.id)) : contextItems;
  }, [contextItems, view.parts]);

  const row = { ref, ...rest };
  // A ticket receipt ("2 files added to ticket #1003") is one centred chip: no face, no name line, no time.
  if (openframeTicketFiles) {
    return (
      <div
        className={cn('relative flex justify-center', CHAT_MESSAGE_ROW_PADDING_CLASS, className)}
        data-testid="openframe-ticket-files-receipt"
        {...row}
      >
        <StatusBadge
          variant="card"
          colorScheme="default"
          staticText
          text={openFrameTicketFilesText(openframeTicketFiles)}
        />
      </div>
    );
  }
  // A system line (e.g. a technician joining) draws as an in-thread receipt card rather than as an author row with no
  // body.
  const systemText = author.systemLine || name;
  if (isSystem && systemText) {
    return (
      <div className={cn('relative', CHAT_MESSAGE_ROW_PADDING_CLASS, className)} {...row}>
        <SystemEventMessage text={systemText} timestamp={timestamp} />
      </div>
    );
  }

  // The playbook the message started, for an operator.
  const startedPlaybook = approvalVariant === 'client' ? undefined : playbookCommand;
  const sentAt = timestamp
    ? [formatMessageTimestamp(timestamp), startedPlaybook && commandWithoutRecord(startedPlaybook)]
        .filter(Boolean)
        .join(' · ')
    : '';
  return (
    <MessageCitationsProvider value={citations}>
      <div className={cn('relative', CHAT_MESSAGE_ROW_PADDING_CLASS, className)} {...row}>
        {/* Single-column GRID, not `flex flex-col`, here, in the part stack, in the thread's per-message wrapper and in
          the card/video pair (entity-cards/dispatch): WebKit re-lays-out the children of every nested column flexbox to
          measure them, so the cost compounds per level. One 9-level Mingo reply took ~155ms of layout per drawer-resize
          frame in Safari / the desktop WKWebView vs ~9ms as grid (Chrome: ~2ms either way). */}
        <div className={CHAT_MESSAGE_STACK_CLASS}>
          <MessageHeader
            author={author}
            showAvatar={showAvatar}
            avatar={avatar}
            assistantIcon={assistantIcon}
            assistantType={assistantType}
            sentAt={sentAt}
            sentAtMayCut={!!startedPlaybook}
          />
          {(!isSystem || view.parts.length > 0) && (
            <MessageBody view={view} progress={progress} interrupted={interrupted} />
          )}
          {/* OpenFrame files (Figma `chat/user-message`): under the bubble, before the time. Hub file parts are drawn
            inside the bubble and never here. */}
          {openframeAttachments && openframeAttachments.length > 0 && (
            <OpenFrameMessageAttachments
              attachments={openframeAttachments}
              align={isUser ? 'end' : 'start'}
              onOpenAttachment={onOpenAttachment}
              resolveAttachmentPreview={resolveAttachmentPreview}
            />
          )}
          {sentAt && !showName && (
            <span
              className={cn(
                'min-w-0 max-w-full truncate text-ods-text-secondary text-h6',
                isUser && 'justify-self-end',
              )}
            >
              {sentAt}
            </span>
          )}
          {/* Attached entity-context chips (user bubbles). Read-only: no remove affordance once the message is sent
            (Figma 31:28709). */}
          {stripContextItems && stripContextItems.length > 0 && (
            <ChatContextChipStrip
              items={stripContextItems}
              resolveIcon={resolveContextIcon}
              renderItem={renderContextItem}
              className="mt-2"
            />
          )}
        </div>
      </div>
    </MessageCitationsProvider>
  );
});

ChatMessageEnhanced.displayName = 'ChatMessageEnhanced';

const MemoizedChatMessageEnhanced = memo(ChatMessageEnhanced, isSameMessage);

MemoizedChatMessageEnhanced.displayName = 'MemoizedChatMessageEnhanced';

export { MemoizedChatMessageEnhanced as ChatMessageEnhanced };
