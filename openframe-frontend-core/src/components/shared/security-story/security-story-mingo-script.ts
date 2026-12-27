/** A story's Mingo run: the agent, the host's MCP address, and the conversation its window plays. */

import type { DemoConversationData } from '../../../types/demo-conversation';
import type { SecurityStoryScript } from '../../../types/security-story';
import {
  AGENT_ASKS_BEFORE_CHANGES,
  AGENT_CHECKS_FIRST,
  SAMPLE_REPORT_INTRO,
  SECURITY_STORY_AGENT,
} from '../../../utils/security-story-copy';

/** The agent the run is Mingo's: its slug in avatar management. */
export const MINGO = SECURITY_STORY_AGENT;

/** The host's MCP server address: the window offers its MCP view. */
export interface SecurityStoryMingoMcp {
  url: string;
  /** How to add the MCP server to an AI tool (the host's page). */
  setupHref?: string;
}

/**
 * The run as the chat shows it: a person sends the story's own command, and its playbook's steps run, asking once before
 * the ones that change something. A story with a conversation of its own (`demo`) plays that one.
 */
export function mingoRunConversation(script: SecurityStoryScript, title: string): DemoConversationData {
  if (script.demo) return { ...script.demo.conversation, request: script.command || script.demo.conversation.request };
  const asks = script.steps.some(step => step.waitsForOk);
  return {
    id: script.command || title,
    request: script.command || title,
    reply: AGENT_CHECKS_FIRST,
    run: { title, steps: script.steps },
    approval: asks ? { question: AGENT_ASKS_BEFORE_CHANGES, approvedBy: 'you' } : null,
    // The playbook's own sample run, from an office that does not exist.
    outcome: script.example ? `${SAMPLE_REPORT_INTRO}\n\n${script.example}` : null,
  };
}
