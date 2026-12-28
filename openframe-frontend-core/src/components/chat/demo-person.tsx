'use client';

import type { DemoConversationPerson } from '../../types/demo-conversation';
import { Span } from '../ui/typography';
import { DemoPersonFace } from './demo-person-face';

/** The size of the face beside a name in a chat window's header. */
const FACE_PX = 24;

/** Who a demo's chat window is talking to, at the end of its header: their face and their name, or `label` in its place. */
export function DemoPerson({
  person,
  agent,
  label = person.name,
}: {
  person: DemoConversationPerson;
  /** The slug of the agent whose window it is. */
  agent: string;
  label?: string;
}) {
  return (
    <span className="flex min-w-0 items-center gap-[var(--spacing-system-xsf)]">
      <DemoPersonFace person={person} agent={agent} sizePx={FACE_PX} />
      <Span className="truncate">{label}</Span>
    </span>
  );
}
