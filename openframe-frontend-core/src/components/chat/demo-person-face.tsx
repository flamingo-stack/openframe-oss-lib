'use client';

import type { CSSProperties } from 'react';

import type { DemoConversationPerson } from '../../types/demo-conversation';
import { cn } from '../../utils/cn';
import { useAgentAccents } from '../agent-identity';
import { SquareAvatar } from '../ui/square-avatar';

export interface DemoPersonFaceProps {
  /** Omitted: their loading form. */
  person?: DemoConversationPerson;
  /** The slug of the agent they are talking to; null when there is none. */
  agent: string | null | undefined;
  sizePx: number;
  /** `false` where the host draws a ring of its own: the shape still says who is staff. */
  framed?: boolean;
  className?: string;
}

/**
 * THE picture of someone in a demo, on every page: round for a person who uses a computer, square with a ring for one who
 * looks after them (`person.staff`), the shape the product gives its own staff. The ring is the colour of the agent they
 * talk to, read from its identity here, never passed in; with no agent, the platform's accent.
 */
export function DemoPersonFace({ person, agent, sizePx, framed = true, className }: DemoPersonFaceProps) {
  const accent = useAgentAccents()(agent);
  const ring = !!person?.staff && framed;
  return (
    <SquareAvatar
      src={person?.avatarUrl ?? undefined}
      alt={person?.name}
      fallback={person?.name}
      variant={person?.staff ? 'square' : 'round'}
      sizePx={sizePx}
      loading={!person}
      className={cn('shrink-0', ring && 'ring-2 ring-ods-accent', className)}
      // Tailwind's ring reads this variable, so the agent's colour replaces the platform's.
      style={ring && accent ? ({ '--tw-ring-color': accent } as CSSProperties) : undefined}
    />
  );
}
