/**
 * A demo conversation: one request to an AI agent, played the way the product runs a playbook. The agent answers, its
 * steps run in order, the step that waits asks a person ONCE, and the agent says how it ended. Data only: the drawing is
 * `DemoConversation`. Server-safe.
 */

/** How far a demo conversation has come, in the order it plays. */
export const DEMO_CONVERSATION_PHASES = ['asked', 'answered', 'asking', 'settled', 'closed'] as const;
export type DemoConversationPhase = (typeof DEMO_CONVERSATION_PHASES)[number];

/** How a demo conversation ends. */
export const DEMO_CONVERSATION_RESULTS = ['fixed', 'not_affected', 'scheduled'] as const;
export type DemoConversationResult = (typeof DEMO_CONVERSATION_RESULTS)[number];

/** Someone in a demo conversation, by the words their messages are signed with. */
export interface DemoConversationPerson {
  name: string;
  avatarUrl?: string | null;
}

export interface DemoConversationStep {
  text: string;
  /** The agent asks before it does this one. */
  waitsForOk: boolean;
}

export interface DemoConversationData {
  id: string;
  /** What the person says. Null: the agent found it itself. */
  request: string | null;
  /** The agent's first answer. */
  reply: string | null;
  /** The playbook's steps, under its title. Null: the run shows no steps. */
  run: { title: string; steps: readonly DemoConversationStep[] } | null;
  /** What the agent asks before the step that waits. Null: nothing waits, so nobody is asked. */
  approval: { question: string; approvedBy: string | null } | null;
  /** The agent's last word. */
  outcome: string | null;
  /** The approved change is for later: its step stays to do, and the last word says when. */
  scheduled?: boolean;
}
