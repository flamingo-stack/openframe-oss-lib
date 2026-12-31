/**
 * A question with answers to pick, in every chat: a `data-ask` part of the answer, drawn by the chat's one card. Picking
 * an answer sends its label as the person's next message, and they may always write their own instead.
 *
 * What a host offers its model is stated here once, like `show_records` (`./record-cards`). The hub's chat uses it as it
 * is; OpenFrame's agent has the same tool in Java (`askUser`).
 */

import type { ChatAskPart } from './chat-message';
import { isRecord } from './wire-narrow';

/** The tool the model asks with. */
export const ASK_USER_TOOL_NAME = 'ask_user';

/** How many answers a question offers. */
export const ASK_OPTIONS = { min: 2, max: 4 } as const;

/** The tool's description, the one wording every host offers it with. */
export const ASK_USER_TOOL_DESCRIPTION =
  `Ask the user one question with ${ASK_OPTIONS.min} to ${ASK_OPTIONS.max} answers they can pick, or answer in their own ` +
  'words. Call it whenever you need the user to choose, or you expect one of a few answers, also while a playbook runs, ' +
  'instead of writing the question as text. Ask only what changes what you do next, never what the request, the playbook ' +
  'step or a record already answers, and never instead of an answer you can give now. For an open question with no likely ' +
  'answers, such as a name, ask in text. Never use it to approve an action: an action that needs an OK asks for it by ' +
  'itself. The question is shown as soon as you call this, and your answer ends with it: make it the last call and ask one ' +
  'question at a time. What the user should know first goes in your text before the call; do not repeat the question or ' +
  'its answers there.';

/**
 * A question as a wire, a tool call or a stored row holds it, or null when there is nothing to ask: no question, or no
 * answer with a label. The number of answers is a rule of the tool, not of what is drawn: a stored question stays readable.
 */
export function parseAsk(raw: unknown): ChatAskPart['data'] | null {
  if (!isRecord(raw)) return null;
  const question = typeof raw.question === 'string' ? raw.question.trim() : '';
  const options = (Array.isArray(raw.options) ? raw.options : []).filter(isRecord).flatMap(option => {
    const label = typeof option.label === 'string' ? option.label.trim() : '';
    const description = typeof option.description === 'string' ? option.description.trim() : '';
    return label ? [{ label, ...(description ? { description } : {}) }] : [];
  });
  if (!question || options.length === 0) return null;
  return { question, options, ...(raw.listedOnly === true ? { listedOnly: true } : {}) };
}
