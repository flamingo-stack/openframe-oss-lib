'use client';

/**
 * `<DemoConversation>`: one demo conversation, played through the product's own thread (`ChatMessageList`) the way a live
 * one arrives: the request lands, the agent types, its answer streams in, the step card moves in place, the approval
 * waits and is given, and the agent says how it ended. The thread scrolls, follows and can be read back as in the app.
 *
 * It plays while it is on screen (`useAutoplay`), holds when it is finished, then plays again, or hands over to
 * `onFinished` (a surface that tells several). Under reduced motion it is the finished conversation. It fills its host's
 * height, so nothing around it moves (`DemoChatWindow`). The chat's own code is fetched once it is about to be seen.
 */

import { lazy, Suspense, useState } from 'react';

import { useInView } from '../../hooks/ui/use-in-view';
import type { DemoConversationData, DemoConversationPerson } from '../../types/demo-conversation';
import { useLoadingScope } from '../ui/loading-scope';
import { ChatMessageListSkeleton } from './chat-message-skeleton';

const Player = lazy(() =>
  import('./demo-conversation-player').then(module => ({ default: module.DemoConversationPlayer })),
);

/** How far off screen the chat's code starts loading. */
const NEAR = '600px';

export interface DemoConversationProps {
  /** The conversation. Not needed while `loading`. */
  conversation?: DemoConversationData;
  /** The slug of the agent that answers. */
  agent: string;
  /** Who asks. */
  asker?: DemoConversationPerson | null;
  /** Once it has finished and stood a while. Left out, it plays again. `null`: it stays finished, to be read. */
  onFinished?: (() => void) | null;
  /** It is still read: the thread draws its own loading form. */
  loading?: boolean;
}

/** The thread's own loading form, clipped to the host's height. Silent while only the chat's code is on its way. */
function DemoConversationSkeleton({ announce }: { announce: boolean }) {
  return <ChatMessageListSkeleton region={announce} fill fullWidth />;
}

export function DemoConversation({ loading: loadingProp, ...props }: DemoConversationProps) {
  const loading = useLoadingScope() || !!loadingProp;
  const { ref, inView } = useInView<HTMLDivElement>({ rootMargin: NEAR });
  // Latched: a demo that has played keeps its place when it scrolls away.
  const [reached, setReached] = useState(false);
  if (inView && !reached) setReached(true);
  const { conversation } = props;
  return (
    <div ref={ref} className="flex min-h-0 flex-1 flex-col">
      {loading || !conversation || !reached ? (
        <DemoConversationSkeleton announce={loading} />
      ) : (
        // loading-standard-ok(RAW_SUSPENSE): waits on the chat's CODE (React.lazy), never on a read
        <Suspense fallback={<DemoConversationSkeleton announce={false} />}>
          {/* Another conversation is another run, from its first word. */}
          <Player key={conversation.id} {...props} conversation={conversation} />
        </Suspense>
      )}
    </div>
  );
}
