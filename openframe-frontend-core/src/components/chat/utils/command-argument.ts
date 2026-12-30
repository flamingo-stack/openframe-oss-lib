/**
 * What is written after a command, read the one way: `/blogs words`, `/blogs "one record"` (Find) and
 * `/blogs display "one record"` (Show one). The quotes and the word `display` are the command's form, never part of what
 * is looked for, and a record picked for it is written back in the same form.
 */

import type { SlashCommandSummary } from '../types/component.types';
import { formatSingularLookupInvocation } from './slash-dispatch-utils';

/** The action that shows a record as it is stored. */
export const DISPLAY_ACTION_ID = 'display';

/** The form a command's argument is written in. */
type ArgumentForm = 'words' | 'find' | 'display';

const DISPLAY = new RegExp(`^${DISPLAY_ACTION_ID}\\s+([\\s\\S]+)$`, 'i');
const QUOTED = /^"([\s\S]*?)"?$/;

const WRITE: Record<ArgumentForm, (commandId: string, value: string) => string> = {
  words: (commandId, value) => `/${commandId} ${value}`,
  find: (commandId, value) => (value ? formatSingularLookupInvocation(commandId, value) : `/${commandId} ""`),
  display: (commandId, value) =>
    value
      ? formatSingularLookupInvocation(`${commandId} ${DISPLAY_ACTION_ID}`, value)
      : `/${commandId} ${DISPLAY_ACTION_ID} ""`,
};

/** A command with `value` after it, in one of its forms. */
export const writeCommandArgument = (form: ArgumentForm, commandId: string, value: string): string =>
  WRITE[form](commandId, value);

export interface CommandArgument {
  /** What is looked for: the words without the command's form around them. */
  query: string;
  form: ArgumentForm;
}

/** What is asked to be shown as it is stored (`display <value>`), as it was typed; null for words of any other form. */
export const shownArgument = (typed: string): string | null => DISPLAY.exec(typed.trim())?.[1].trim() ?? null;

export function readCommandArgument(command: Pick<SlashCommandSummary, 'actions'>, typed: string): CommandArgument {
  const text = typed.trim();
  const shown = command.actions.some(action => action.id === DISPLAY_ACTION_ID) ? shownArgument(text) : null;
  const rest = shown ?? text;
  const quoted = QUOTED.exec(rest);
  return {
    query: quoted ? quoted[1].trim() : rest,
    form: shown ? 'display' : quoted ? 'find' : 'words',
  };
}
