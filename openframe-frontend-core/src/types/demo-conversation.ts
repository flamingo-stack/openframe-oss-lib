/**
 * A demo conversation: one request to an AI agent, played the way the product runs a playbook. The agent answers, its
 * steps run in order, the step that waits asks a person ONCE, and the agent says how it ended. Data only: the drawing is
 * `DemoConversation`, which plays it through
 * the product's own chat. Server-safe.
 */

/** How a demo conversation ends. */
export const DEMO_CONVERSATION_RESULTS = ['fixed', 'not_affected', 'scheduled'] as const;
export type DemoConversationResult = (typeof DEMO_CONVERSATION_RESULTS)[number];

/** Someone in a demo conversation: the name and face their messages are signed with, and what they do there. */
export interface DemoConversationPerson {
  name: string;
  /** "Office manager". */
  role?: string | null;
  /** The kind of business they work for ("Winery"): never its name. */
  business?: string | null;
  avatarUrl?: string | null;
  /** They look after the computers (an admin, a technician), rather than use one. */
  staff?: boolean;
}

/** One step the agent takes, in a demo and in a story's own playbook. */
export interface DemoConversationStep {
  text: string;
  /** The agent asks before it does this one. */
  waitsForOk: boolean;
}

/** One more question once the run is over, and what the agent answers. */
export interface DemoConversationFollowUp {
  request: string;
  reply: string;
}

export interface DemoConversationData {
  id: string;
  /** What the agent says before anyone asks. */
  greeting?: string | null;
  /** What the person says. Null: the agent found it itself. */
  request: string | null;
  /** The agent's first answer. */
  reply: string | null;
  /** The playbook's steps, under its title. Null: the run shows no steps. */
  run: { title: string; steps: readonly DemoConversationStep[] } | null;
  /** What the checks found: said before the question, or after the last step when nothing waits. */
  findings?: string | null;
  /** What the agent asks before the step that waits. Null: nothing waits, so nobody is asked. */
  approval: {
    question: string;
    approvedBy: string | null;
    /** Said right after the yes. */ approved?: string | null;
  } | null;
  /** The agent's last word. */
  outcome: string | null;
  followUps?: readonly DemoConversationFollowUp[];
  /** The approved change is for later: its step stays to do, and the last word says when. */
  scheduled?: boolean;
}
