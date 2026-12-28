import { textOfParts } from '../../../chat-protocol/chat-message';
import type { ChatMessageEnhancedProps } from '../types';

export interface MessageAuthor {
  /** Written by a person, or said to the thread; the agent's turns are not. */
  isHuman: boolean;
  /** The viewer's own turn: the bubble on the right. */
  isUser: boolean;
  /** A line said to the thread ("a technician joined"). */
  isSystem: boolean;
  /** The words of a system row, which are its name line. */
  systemLine: string;
  /** Always there, for assistive tech and on hover. */
  displayName: string;
  /** Write the name on an incoming turn. */
  showName: boolean;
  /** Write it beside the face of the viewer's own bubble. */
  showSelfName: boolean;
}

/**
 * Who speaks in a message, and whether their name is written. A `user` row is a PERSON (the end user, a technician); a
 * `system` row is a line said to the thread; the agent's turns are `assistant`. Which person is the viewer is the thread's
 * call (`selfAuthorType`): the viewer's own turns draw as the bubble on the right, another person's as an incoming reply.
 *
 * The NAME is written only where it is the information itself: a system line and another person answering (a technician in
 * the end user's thread). Mingo sends the admin's own turns as `admin` too; those are the user's words and draw as such. A
 * thread of several parties names every turn (`nameEveryTurn`: a ticket, where an end user, the agent and any number of
 * technicians write): the agent's turn as an incoming one, the viewer's own bubble with the name beside the face.
 */
export function messageAuthorOf(
  props: Pick<
    ChatMessageEnhancedProps,
    'role' | 'parts' | 'name' | 'authorType' | 'assistantType' | 'selfAuthorType' | 'nameEveryTurn'
  >,
): MessageAuthor {
  const { role, parts, name, assistantType, selfAuthorType, nameEveryTurn = false } = props;
  const isSystemRow = role === 'system';
  const isHuman = role === 'user' || isSystemRow;
  const agent = assistantType === 'mingo' ? 'mingo' : 'fae';
  const authorType = props.authorType ?? (isSystemRow ? 'system' : isHuman ? 'user' : agent);
  const isSystem = authorType === 'system';
  const isOtherPerson = isHuman && selfAuthorType !== undefined && !isSystem && authorType !== selfAuthorType;
  const isUser = isHuman && !isOtherPerson;
  const systemLine = isSystemRow ? textOfParts(parts) : '';
  return {
    isHuman,
    isUser,
    isSystem,
    systemLine,
    displayName: systemLine || name || (isHuman ? 'User' : agent === 'mingo' ? 'Mingo' : 'Fae'),
    showName:
      isSystem || isOtherPerson || (authorType === 'admin' && !isUser) || (nameEveryTurn && role === 'assistant'),
    showSelfName: nameEveryTurn && isUser && !isSystem,
  };
}
