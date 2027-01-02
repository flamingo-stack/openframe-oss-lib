/**
 * The one thing a link can bring that is not a page: a playbook's command, written in the message box for the person to
 * send. A website could write it, so it is a command and never free text.
 */

import { PLAYBOOK_NAME_PATTERN } from '../chat-protocol/playbook-name';
import { queryString } from '../utils/query-string';
import { type AppLink, type AppLinkContext, appLink, appLinkPage, appLinkUrl, openAppLink } from './link';

/** Where a command is, in both apps. */
const COMMAND_ADDRESS = '/ai/playbook';
const COMMAND_PARAM = 'name';

/** The most a command may be, name and record together, in characters. */
const COMMAND_MAX = 200;
const COMMAND = new RegExp(`^/${PLAYBOOK_NAME_PATTERN}(?: |$)`);

/**
 * What the message box draws as nothing, or on another line, while the model still reads it: a website could hide words
 * behind a command with it. Other spaces (no-break, ideographic) draw as a gap and pass.
 */
const INVISIBLE = /[\p{Cc}\p{Cs}\p{Default_Ignorable_Code_Point}\u2028\u2029]/u;

/** One line of visible characters that starts with a playbook's name (`/disk-cleanup`, `/opensec sharepoint-toolshell`). */
function readCommand(raw: string | null): string | null {
  if (raw === null || INVISIBLE.test(raw)) return null;
  const text = raw.trim();
  return COMMAND.test(text) && [...text].length <= COMMAND_MAX ? text : null;
}

/** Whether a link brings a command, readable or not. */
export function isCommandLink(link: Pick<AppLink, 'address'>): boolean {
  return appLinkPage(link) === COMMAND_ADDRESS;
}

/** The command a link brings, or null for any other link and for one that is not a command. */
export function commandOf(link: Pick<AppLink, 'address'>): string | null {
  if (!isCommandLink(link)) return null;
  return readCommand(new URLSearchParams(link.address?.split('?')[1]).get(COMMAND_PARAM));
}

/** The link that writes a command: `commandLink('/disk-cleanup')`. One its reader would refuse only opens the app. */
export function commandLink(command: string, context: Partial<AppLinkContext> = {}): string {
  if (readCommand(command) === null) return appLinkUrl(openAppLink(context));
  return appLink(`${COMMAND_ADDRESS}?${queryString({ [COMMAND_PARAM]: command })}`, context);
}
