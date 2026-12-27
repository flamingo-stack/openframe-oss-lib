'use client';

/**
 * The playing half of `DemoConversation`: the product's own thread, fed frame by frame. Its own module, because the thread
 * brings the chat's renderers with it, and a page pays for them only once the demo is about to be seen.
 */

import { useMemo, useState } from 'react';

import { useAutoplay } from '../../hooks/ui/use-autoplay';
import { useInView } from '../../hooks/ui/use-in-view';
import { useResumableTimeout } from '../../hooks/ui/use-resumable-timeout';
import type { DemoConversationData } from '../../types/demo-conversation';
import { AgentAvatar } from '../agent-mark';
import { CHAT_MESSAGE_FACE_PX } from './chat-message-layout';
import { ChatMessageList } from './chat-message-list';
import type { DemoConversationProps } from './demo-conversation';
import { useScriptedStream } from './hooks/use-scripted-stream';
import { ASSISTANT_TYPE } from './types/chat.types';
import { demoConversationFrames, type DemoAnswer } from './utils/demo-conversation-script';

/** How long the finished conversation stands before the next one: time to read its end. */
const FINISHED_MS = 7000;

export function DemoConversationPlayer({
  conversation,
  agent,
  asker = null,
  onFinished,
}: DemoConversationProps & { conversation: DemoConversationData }) {
  const [round, setRound] = useState(0);
  // What the visitor answered, and in which round: the demo goes on at once, as the chat would.
  const [answered, setAnswered] = useState<{ round: number; answer: DemoAnswer } | null>(null);
  const { ref, inView } = useInView<HTMLDivElement>({ threshold: 0.3 });
  const auto = useAutoplay(inView);

  const answer = answered?.round === round ? answered.answer : null;
  // The conversation takes place when it is watched, as its messages say.
  const [at] = useState(() => new Date().toISOString());
  const { name, avatarUrl } = asker ?? {};
  const frames = useMemo(
    () => demoConversationFrames(conversation, { asker: name ? { name, avatarUrl } : null, answer, at }),
    [conversation, name, avatarUrl, answer, at],
  );
  const frame = useScriptedStream(frames, round, true, !auto.playing);
  const finished = frame === frames[frames.length - 1];

  useResumableTimeout({
    running: auto.playing && finished && onFinished !== null,
    durationMs: FINISHED_MS,
    resetKey: `${round}:${finished}`,
    onElapsed: () => (onFinished ? onFinished() : setRound(current => current + 1)),
  });

  const { release } = auto;
  const actions = useMemo(() => {
    const say = (given: DemoAnswer) => () => {
      setAnswered({ round, answer: given });
      release();
    };
    return { approve: say('approved'), reject: say('rejected') };
  }, [round, release]);
  // The chat draws these by name; any other agent draws its own identity's picture.
  const assistantType = Object.values(ASSISTANT_TYPE).find(known => known === agent);

  return (
    <div ref={ref} {...auto.holdProps} className="flex min-h-0 flex-1 flex-col">
      <ChatMessageList
        messages={frame.messages}
        dialogId={`${conversation.id}:${round}`}
        isTyping={frame.typing}
        assistantType={assistantType}
        assistantIcon={assistantType ? undefined : <AgentAvatar agent={agent} size={CHAT_MESSAGE_FACE_PX} />}
        approvalVariant="client"
        actions={actions}
        // The page keeps scrolling over a demo, as over anything else on it.
        overscrollContain={false}
        // Who says what, by name: a visitor meets these people here for the first time.
        nameEveryTurn
        fullWidth
      />
    </div>
  );
}
