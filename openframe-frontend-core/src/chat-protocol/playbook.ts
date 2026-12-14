/**
 * Playbooks on the chat's wire (CU-17tkuw6dcd9): one thing a chat can do, started by a chip, a `/name` command or a
 * command with one record after it, on every host.
 *
 * A turn says which playbook it starts with `playbook` on the request. The answer may carry two data parts, the AI SDK's
 * app slot: `data-playbook-inputs`, the one form card for what is still missing, and `data-playbook-steps`, the run's
 * progress. Both are stored with the message, so a reload shows the same run. Server-safe: no React, no browser APIs.
 */
import { isRecord } from './wire-narrow';

/** What a person types for one record after a command: its slug, version or name. */
export interface PlaybookCommandRecord {
  id: string;
}

/**
 * THE `/name` or `/name <record>` string. The name is the playbook's own, read from its row, so no command is spelled
 * in code. A playbook with no name belongs to a record and is reached by the command that takes that record.
 */
export function playbookCommand(playbook: { name: string | null }, record?: PlaybookCommandRecord | null): string {
  const command = playbook.name ? `/${playbook.name}` : '';
  return record ? `${command} ${record.id}`.trim() : command;
}

/** A command string in its two parts: the word (`/opensec`) and the record after it, empty when there is none. */
export function splitPlaybookCommand(ref: string): { word: string; record: string } {
  const at = ref.search(/\s/);
  return at === -1 ? { word: ref, record: '' } : { word: ref.slice(0, at), record: ref.slice(at).trim() };
}

/** A playbook's name, as a pattern: its `/name` and its MCP prompt name. */
export const PLAYBOOK_NAME_PATTERN = '[a-z][a-z0-9-]{0,63}';

const COMMAND = new RegExp(`^/(${PLAYBOOK_NAME_PATTERN})(?:\\s([\\s\\S]*))?$`);

/** A typed command in its two parts: the name, and the text after it as it was typed; null for any other text. `typed`
 *  is null until a space follows the name. */
export function readPlaybookCommand(text: string): { name: string; typed: string | null } | null {
  const match = COMMAND.exec(text);
  return match && { name: match[1], typed: match[2] ?? null };
}

/** The name a command string starts with, without its slash. */
export function playbookNameOf(ref: string): string {
  return splitPlaybookCommand(ref).word.replace(/^\//, '');
}

/** How a run started, for its figures. */
export const PLAYBOOK_STARTS = ['chip', 'command', 'record', 'typed', 'search', 'mcp'] as const;
export type PlaybookStart = (typeof PLAYBOOK_STARTS)[number];

/** The most a request may carry about a playbook, in characters: the whole typed command, an input's name and one answer. */
export const PLAYBOOK_WIRE_LIMITS = { ref: 8000, inputName: 40, answer: 2000 } as const;

/** What a request says about the playbook it starts. The message's text stays what the person sees. */
export interface PlaybookRequest {
  /** Its address: `/name`, or `/name <record>`. A one-message playbook's chip sends the message and names it here. */
  ref: string;
  start?: PlaybookStart;
  /** The record the page shows (`record://<type>/<id>`), hub content only: a command that takes one starts from it. An
   *  OpenFrame record is never named here, because OpenFrame's records stay in OpenFrame. */
  page?: string;
  /** The form card's answers, by input name. */
  inputs?: Record<string, string>;
}

/** A playbook as a list shows it: the same row for a chip, the `/` menu, `find_playbooks` and the follow-ups. */
export interface PlaybookSummary {
  /** Its address: `/name`, `/name <record>`. */
  ref: string;
  title: string;
  subtitle?: string;
  /** What a tap sends: the message of a one-message playbook, else the command. */
  prompt: string;
  /** The kind of record the command takes after it, in words ("release"); absent when it takes none. */
  recordType?: string;
  /** What it asks for before it starts. */
  inputs?: { name: string; question: string; required: boolean }[];
  stepCount: number;
}

/** A value to pick: what is sent, and how it reads. */
export interface ChatPlaybookOption {
  value: string;
  label: string;
}

/** The name the form card gives the command's own record. Not an input name a playbook can have. */
export const PLAYBOOK_RECORD_FIELD = '$record';

/** Where a known answer came from: what was asked with, or what the playbook uses when nothing is given. */
export const PLAYBOOK_ANSWER_ORIGINS = ['command', 'default'] as const;

export interface ChatPlaybookField {
  /** The input's name, or `PLAYBOOK_RECORD_FIELD` for the record after the command. */
  name: string;
  question: string;
  kind: 'text' | 'choice' | 'record';
  /** The choices, or the records offered so far. */
  options?: ChatPlaybookOption[];
  /** The content type a record field picks from; the host searches it as the person types. */
  source?: string;
  many?: boolean;
  required: boolean;
  /** Already known, with where it came from ("from the command"). It can still be changed. */
  value?: ChatPlaybookOption;
  from?: (typeof PLAYBOOK_ANSWER_ORIGINS)[number];
}

/** The form card: everything the command and the page did not fill, asked once. Start sends the same command. */
export interface ChatPlaybookInputsPart {
  type: 'data-playbook-inputs';
  id?: string;
  data: {
    ref: string;
    title: string;
    fields: ChatPlaybookField[];
    /** How the run was asked for, when the form had to ask first: Start says the same. */
    start?: PlaybookStart;
  };
}

/**
 * Where a step is. `explained`: this chat has no tool for it, so it was described and not done. `stopped`: the person
 * ended the run before it, which is not a failure.
 */
export const PLAYBOOK_STEP_STATES = ['todo', 'doing', 'waiting', 'done', 'explained', 'stopped', 'failed'] as const;
export type PlaybookStepState = (typeof PLAYBOOK_STEP_STATES)[number];

/** The states a step ends in: a run with no other left is over. */
export const PLAYBOOK_SETTLED_STATES: readonly PlaybookStepState[] = ['done', 'explained', 'stopped', 'failed'];

/** Who may be asked before a step runs: the IT admin, or the person in the chat. */
export const PLAYBOOK_APPROVERS = ['admin', 'user'] as const;
export type PlaybookApprover = (typeof PLAYBOOK_APPROVERS)[number];

export interface ChatPlaybookStep {
  text: string;
  state: PlaybookStepState;
  /** Who says yes before it runs. */
  approval?: PlaybookApprover;
  /** The product tool it runs with, as the product spells it. */
  tool?: string;
}

/** The run's progress. One part per run, replaced in place (same `id`) as the model reports each step. */
export interface ChatPlaybookStepsPart {
  type: 'data-playbook-steps';
  id: string;
  data: {
    ref: string;
    title: string;
    /** The playbook and the version this run started with. */
    playbookId: string;
    version: number;
    steps: ChatPlaybookStep[];
    /** Opens the same command in OpenFrame, where its tools are. Present when this chat only explains its steps. */
    openUrl?: string;
  };
}

/** The tool whose result, sent as the turn's answer, asks for what a playbook still misses (`{ text, form }`). */
export const PLAYBOOK_FORM_TOOL = 'get_playbook';

/** The tool OpenFrame's agent reports a run with. Its result is the run's progress, so it is never drawn as a tool. */
export const PLAYBOOK_STEP_TOOL = 'playbookStep';

const optionOf = (raw: unknown): ChatPlaybookOption | null =>
  isRecord(raw) && typeof raw.value === 'string' && typeof raw.label === 'string'
    ? { value: raw.value, label: raw.label }
    : null;
/** Values to pick, off the wire: one that is not a value with a label is left out. */
export const parsePlaybookOptions = (raw: unknown): ChatPlaybookOption[] =>
  Array.isArray(raw) ? raw.map(optionOf).filter((option): option is ChatPlaybookOption => option !== null) : [];
const textOf = (raw: unknown): string | undefined => (typeof raw === 'string' && raw.length > 0 ? raw : undefined);

const FIELD_KINDS: readonly ChatPlaybookField['kind'][] = ['text', 'choice', 'record'];

function fieldOf(raw: unknown): ChatPlaybookField | null {
  if (!isRecord(raw) || typeof raw.name !== 'string' || typeof raw.question !== 'string') return null;
  const kind = FIELD_KINDS.find(candidate => candidate === raw.kind);
  if (!kind) return null;
  const options = parsePlaybookOptions(raw.options);
  const value = optionOf(raw.value);
  const source = textOf(raw.source);
  const from = PLAYBOOK_ANSWER_ORIGINS.find(candidate => candidate === raw.from);
  return {
    name: raw.name,
    question: raw.question,
    kind,
    required: raw.required === true,
    ...(options.length > 0 ? { options } : {}),
    ...(source ? { source } : {}),
    ...(raw.many === true ? { many: true } : {}),
    ...(value ? { value } : {}),
    ...(from ? { from } : {}),
  };
}

/** A form card's payload off the wire or out of a stored row; null when it is not one. */
export function parsePlaybookInputs(raw: unknown): ChatPlaybookInputsPart['data'] | null {
  if (!isRecord(raw) || typeof raw.ref !== 'string' || typeof raw.title !== 'string' || !Array.isArray(raw.fields))
    return null;
  const fields = raw.fields.map(fieldOf).filter((field): field is ChatPlaybookField => field !== null);
  const start = PLAYBOOK_STARTS.find(candidate => candidate === raw.start);
  return fields.length > 0 ? { ref: raw.ref, title: raw.title, fields, ...(start ? { start } : {}) } : null;
}

function stepOf(raw: unknown): ChatPlaybookStep | null {
  if (!isRecord(raw) || typeof raw.text !== 'string') return null;
  const approval = PLAYBOOK_APPROVERS.find(candidate => candidate === raw.approval);
  const tool = textOf(raw.tool);
  return {
    text: raw.text,
    state: PLAYBOOK_STEP_STATES.find(candidate => candidate === raw.state) ?? 'todo',
    ...(approval ? { approval } : {}),
    ...(tool ? { tool } : {}),
  };
}

/** A run's progress off the wire or out of a stored row; null when it is not one. */
export function parsePlaybookSteps(raw: unknown): ChatPlaybookStepsPart['data'] | null {
  if (!isRecord(raw) || typeof raw.ref !== 'string' || typeof raw.title !== 'string' || !Array.isArray(raw.steps))
    return null;
  const steps = raw.steps.map(stepOf).filter((step): step is ChatPlaybookStep => step !== null);
  if (steps.length === 0) return null;
  const openUrl = textOf(raw.openUrl);
  return {
    ref: raw.ref,
    title: raw.title,
    playbookId: textOf(raw.playbookId) ?? '',
    version: typeof raw.version === 'number' ? raw.version : 1,
    steps,
    ...(openUrl ? { openUrl } : {}),
  };
}
