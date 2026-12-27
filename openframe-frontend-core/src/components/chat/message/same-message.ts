import type { ChatMessageEnhancedProps } from '../types';

/**
 * What a drawn message depends on, each compared by reference: `parts` is copy-on-write, so an unchanged message keeps
 * its array however long the thread, and the host keeps its renderers, its actions and its context items stable.
 */
const COMPARED: ReadonlyArray<keyof ChatMessageEnhancedProps> = [
  'role',
  'parts',
  'name',
  'avatar',
  'isTyping',
  'showAvatar',
  'assistantType',
  'approvalVariant',
  'playbookCommand',
  'authorType',
  'selfAuthorType',
  'nameEveryTurn',
  'assistantIcon',
  'className',
  'contextItems',
  'resolveContextIcon',
  'renderContextItem',
  'renderRecordChip',
  'renderEntityCard',
  'actions',
  'displayApprovalTypes',
  'progress',
  'interrupted',
  'NavLinkAnchor',
  'openframeAttachments',
  'onOpenAttachment',
  'resolveAttachmentPreview',
  'openframeTicketFiles',
];

export const isSameMessage = (before: ChatMessageEnhancedProps, after: ChatMessageEnhancedProps): boolean =>
  before.timestamp?.getTime() === after.timestamp?.getTime() && COMPARED.every(key => before[key] === after[key]);
