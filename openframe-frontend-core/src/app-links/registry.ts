/**
 * THE list of what an open link can do. Every action is one of four kinds, and the kind is the safety rule: a link
 * writes, shows or fills in, and the person presses the button. None sends, runs, approves, changes or deletes.
 *
 * A page of the app needs no action of its own: `page/view` opens any page that shows something, by the address it has
 * in the app (`/incidents/details?id=…`). The web app says which pages those are, and refuses the ones that start or fill
 * in something.
 *
 * To add an action: one row here, one line in the web app that names its screen, and its cases in `cases.ts`. An
 * action that is released never changes its meaning; a new meaning is a new verb.
 */

import { PLAYBOOK_NAME_PATTERN } from '../chat-protocol/playbook-name';

/** `draft` writes in a new chat's message box, `view` opens a record, `new` a filled-in form, `prepare` a screen where
 *  the person then runs something. */
export type AppLinkKind = 'draft' | 'view' | 'new' | 'prepare';

export const APP_LINK_APPS = ['console', 'fae'] as const;
/** Which app a link is for. Its author says so; it is never detected. */
export type AppLinkApp = (typeof APP_LINK_APPS)[number];

/** The text a link's parameter stands for, or null when it is refused. */
type ReadParam = (raw: string) => string | null;

/** The most a command may be, name and record together, in characters. */
const COMMAND_MAX = 200;
const COMMAND = new RegExp(`^/${PLAYBOOK_NAME_PATTERN}(?: |$)`);

/**
 * What the message box draws as nothing, or on another line, while the model still reads it: a website could hide words
 * behind a command with it. Other spaces (no-break, ideographic) draw as a gap and pass.
 */
const INVISIBLE = /[\p{Cc}\p{Cs}\p{Default_Ignorable_Code_Point}\u2028\u2029]/u;

/** One line of visible characters that starts with a playbook's name (`/disk-cleanup`, `/opensec sharepoint-toolshell`). */
const command: ReadParam = raw => {
  if (INVISIBLE.test(raw)) return null;
  const text = raw.trim();
  return COMMAND.test(text) && [...text].length <= COMMAND_MAX ? text : null;
};

/** A record's id as our own addresses carry it: a database id or a Relay global id. */
const recordId: ReadParam = raw => (/^[\w.:=+/-]{1,256}$/.test(raw) ? raw : null);

/** The most a page's address may be, its query included. */
const PAGE_MAX = 1024;
const PAGE = /^(?:\/[\w-][\w.-]*)+\/?(?:\?[^#\\\s]*)?$/;

/** A page's address inside the app, from the first slash: never another site's, and with no `..` to climb with. */
const appPage: ReadParam = raw => (raw.length <= PAGE_MAX && !INVISIBLE.test(raw) && PAGE.test(raw) ? raw : null);

interface ActionSpec {
  kind: AppLinkKind;
  apps: readonly AppLinkApp[];
  /** Every parameter is required. */
  params: Readonly<Record<string, ReadParam>>;
}

export const APP_LINK_ACTIONS = {
  'ai/playbook': { kind: 'draft', apps: ['console', 'fae'], params: { name: command } },
  'ticket/view': { kind: 'view', apps: ['console'], params: { id: recordId } },
  'device/view': { kind: 'view', apps: ['console'], params: { id: recordId } },
  'page/view': { kind: 'view', apps: ['console'], params: { path: appPage } },
} as const satisfies Record<string, ActionSpec>;

export type AppLinkAction = keyof typeof APP_LINK_ACTIONS;
export type AppLinkParams<A extends AppLinkAction> = Record<keyof (typeof APP_LINK_ACTIONS)[A]['params'], string>;

/** A map, so a link that names an object's own property (`constructor`) names no action. */
const SPECS: ReadonlyMap<string, ActionSpec> = new Map(Object.entries(APP_LINK_ACTIONS));

export function appLinkActionSpec(action: string): ActionSpec | null {
  return SPECS.get(action) ?? null;
}
