/**
 * Playbooks on the chat's wire (CU-17tkuw6dcd9): one thing a chat can do, started by a chip, a `/name` command or a
 * command with one record after it, on every host.
 *
 * Two words, one meaning each, in every name here and in the chat: a PLAYBOOK is what runs, and a (slash) COMMAND is how
 * one is written and typed (`/name`, `/group name`). So a message has the playbook it started, `metadata.playbookCommand`
 * is that playbook's command, and the `/` menu lists the commands. Which of them a message started is the server's to say.
 *
 * A turn says which playbook it starts with `playbook` on the request. The answer may carry two data parts, the AI SDK's
 * app slot: `data-playbook-inputs`, the one form card for what is still missing, and `data-playbook-steps`, the run's
 * progress. Both are stored with the message, so a reload shows the same run. Server-safe: no React, no browser APIs.
 */
import { OPENFRAME_APP_SCHEME } from '../utils/openframe-app-link';
import { UNSAFE_URL_CHARS, isSameOriginPath } from '../utils/url-safety';
import { isRecord } from './wire-narrow';

/** What a person types for one record after a command: its slug, version or name. */
export interface PlaybookCommandRecord {
  id: string;
}

/** A command's address with the record it is about after it: `/name <record>`, or `/group name <record>`. */
export const commandAbout = (command: string, record?: string | null): string =>
  record ? `${command} ${record}`.trim() : command;

/**
 * THE `/name` or `/name <record>` string. The name is the playbook's own, read from its row, so no command is spelled
 * in code. A playbook with no name belongs to a record and is reached by the command that takes that record.
 */
export function playbookCommand(playbook: { name: string | null }, record?: PlaybookCommandRecord | null): string {
  return commandAbout(playbook.name ? `/${playbook.name}` : '', record?.id);
}

/** The longest a playbook's name may be. */
export const PLAYBOOK_NAME_MAX = 64;

/** A playbook's name, as a pattern: its `/name` and its MCP prompt name. */
export const PLAYBOOK_NAME_PATTERN = `[a-z][a-z0-9-]{0,${PLAYBOOK_NAME_MAX - 1}}`;

/** How many chips a new chat tells under its greeting when it has no cards of its own. */
export const PLAYBOOK_TOLD_CHIPS_LIMIT = 4;

const COMMAND = new RegExp(`^/(${PLAYBOOK_NAME_PATTERN})(?:\\s([\\s\\S]*))?$`);

/** A typed command in its two parts: the name, and the text after it as it was typed; null for any other text. `typed`
 *  is null until a space follows the name. */
export function readPlaybookCommand(text: string): { name: string; typed: string | null } | null {
  const match = COMMAND.exec(text);
  return match && { name: match[1], typed: match[2] ?? null };
}

/** How a run started, for its figures. */
export const PLAYBOOK_STARTS = ['chip', 'command', 'record', 'typed', 'search', 'mcp'] as const;
export type PlaybookStart = (typeof PLAYBOOK_STARTS)[number];

/** The most a request may carry about a playbook: the characters of the whole typed command, of an input's name and of
 *  one answer, and how many answers (the most inputs a playbook has). */
export const PLAYBOOK_WIRE_LIMITS = { ref: 8000, inputName: 40, answer: 2000, answers: 8 } as const;

/** What a request says about the playbook it starts. The message's text stays what the person sees. */
export interface PlaybookRequest {
  /** Its address, as it is typed: `/name` or `/group name`, then its record. */
  ref: string;
  start?: PlaybookStart;
  /** The record the page shows (`record://<type>/<id>`), hub content only: a command that takes one starts from it. An
   *  OpenFrame record is never named here, because OpenFrame's records stay in OpenFrame. */
  page?: string;
  /** The form card's answers, by input name. */
  inputs?: Record<string, string>;
}

/** What a chip carries about the playbook it starts. */
export interface PlaybookChip {
  /** The playbook the chip starts, by its address (`/disk-cleanup`). Absent on a plain chip. */
  playbook?: string;
  /** What the page answers for it, by input name: sent with a tap as the request's `inputs`. */
  answers?: Record<string, string>;
}

/** What a chip's send says about the playbook it starts, with what the page answers for it; nothing for a plain chip. */
export function playbookStartedByChip(chip: PlaybookChip): PlaybookRequest | undefined {
  return chip.playbook
    ? { ref: chip.playbook, start: 'chip', ...(chip.answers ? { inputs: chip.answers } : {}) }
    : undefined;
}

/**
 * THE rule for what a tap on a chip sends, whatever draws it. One that starts a playbook sends the words the person
 * tapped: the playbook holds its own instructions and is named beside them, so neither they nor its command are ever
 * written as the person's message. A plain chip sends its prompt, which is all the assistant is told.
 */
export function sentByChip(chip: PlaybookChip & { label: string; prompt?: string }): {
  text: string;
  playbook?: PlaybookRequest;
} {
  const playbook = playbookStartedByChip(chip);
  return playbook ? { text: chip.label, playbook } : { text: chip.prompt ?? chip.label };
}

/**
 * THE rule for the playbook a message starts, whoever sends it: the one named beside it (a tap, a form's answers), else
 * the command the message itself is. So a typed command is sent, stored and shown exactly as a tapped one.
 */
export function playbookOfMessage(text: string, named?: PlaybookRequest): PlaybookRequest | undefined {
  if (named) return named;
  const ref = text.trim();
  return readPlaybookCommand(ref) && ref.length <= PLAYBOOK_WIRE_LIMITS.ref ? { ref } : undefined;
}

/** A playbook as a list shows it: the same row for a chip, the `/` menu, `find_playbooks` and the follow-ups. */
export interface PlaybookSummary {
  /** Its address, as it is typed: `/name` or `/group name`, then its record. */
  ref: string;
  title: string;
  subtitle?: string;
  /** What a host that cannot start a playbook sends instead, as the person's words. One that can sends the title, with
   *  `ref` beside it (`sentByChip`). */
  prompt: string;
  /** The kind of record the command takes after it, in words ("release"); absent when it takes none. */
  recordType?: string;
  /** What it asks for before it starts. */
  inputs?: { name: string; question: string; required: boolean }[];
  /** What the page already answers, by input name: a question that picks the page's own record (`record://device/<id>`).
   *  A tap sends them as the request's `inputs`, as if they were picked in the form. */
  answers?: Record<string, string>;
  stepCount: number;
}

/** A value to pick: what is sent, and how it reads. */
export interface ChatPlaybookOption {
  value: string;
  label: string;
  /** A playbook picked from its group that works on one record: the kind it takes next (`device`), and what it is called. */
  takes?: { source: string; noun: string };
}

/** The record source of a group command (`/devices`): what it takes first is one of its playbooks. */
export const PLAYBOOK_GROUP_SOURCE = 'playbooks';
/** What a group command calls what it takes first. */
export const PLAYBOOK_GROUP_NOUN = 'playbook';

/** The name the form card gives the command's own record. Not an input name a playbook can have. */
export const PLAYBOOK_RECORD_FIELD = '$record';

/** Several picks of one question, as the one line a message and a request carry. */
export const PLAYBOOK_PICKS_SEPARATOR = ', ';

/** Where a known answer came from: what was asked with, or what the playbook uses when nothing is given. */
export const PLAYBOOK_ANSWER_ORIGINS = ['command', 'default'] as const;
export type PlaybookAnswerOrigin = (typeof PLAYBOOK_ANSWER_ORIGINS)[number];

/** What a form field is answered with: words, one of its choices, or a record. */
export const PLAYBOOK_FIELD_KINDS = ['text', 'choice', 'record'] as const;
export type PlaybookFieldKind = (typeof PLAYBOOK_FIELD_KINDS)[number];

export interface ChatPlaybookField {
  /** The input's name, or `PLAYBOOK_RECORD_FIELD` for the record after the command. */
  name: string;
  question: string;
  kind: PlaybookFieldKind;
  /** The choices, or the records offered so far. */
  options?: ChatPlaybookOption[];
  /** The content type a record field picks from; the host searches it as the person types. */
  source?: string;
  many?: boolean;
  /** Only its choices are taken. Absent: the person may also answer in their own words. */
  listedOnly?: boolean;
  required: boolean;
  /** Already known, with where it came from ("from the command"). It can still be changed. */
  value?: ChatPlaybookOption;
  from?: PlaybookAnswerOrigin;
}

/** The form card: everything the command and the page did not fill, asked once. Start sends the same command. */
export interface ChatPlaybookInputsPart {
  type: 'data-playbook-inputs';
  id?: string;
  data: {
    /** The playbook's address, as it is typed; without its record while the form asks for one. */
    ref: string;
    title: string;
    fields: ChatPlaybookField[];
    /** How the run was asked for, when the form had to ask first: Start says the same. */
    start?: PlaybookStart;
  };
}

/**
 * Where a step is. `waiting`: the assistant asked the person something and goes on with the answer. Who may allow an
 * action is never a step's to say: the approval card of the action itself asks, by the host's own rules. `explained`:
 * this chat has no tool for it, so it was described and not done. `stopped`: the person ended the run before it, which
 * is not a failure.
 */
export const PLAYBOOK_STEP_STATES = ['todo', 'doing', 'waiting', 'done', 'explained', 'stopped', 'failed'] as const;
export type PlaybookStepState = (typeof PLAYBOOK_STEP_STATES)[number];

/** The states a step ends in: a run with no other left is over. */
export const PLAYBOOK_SETTLED_STATES: readonly PlaybookStepState[] = ['done', 'explained', 'stopped', 'failed'];

export interface ChatPlaybookStep {
  text: string;
  state: PlaybookStepState;
  /** The product tool it runs with, as the product spells it. */
  tool?: string;
}

/** The run's progress. One part per run, replaced in place (same `id`) as the model reports each step. */
export interface ChatPlaybookStepsPart {
  type: 'data-playbook-steps';
  /** The run (`playbookPlanId`), whatever id the wire or a stored row gave the part. */
  id: string;
  data: {
    ref: string;
    title: string;
    /** What the run is about, before its steps: the record's own background (a security story's "what happened"), else
     *  the playbook's one-line description. Absent when neither is written. */
    summary?: string;
    /** One run: the same on every answer that continues it (OpenFrame's agent mints it too). Absent on an old card. */
    runId?: string;
    /** The playbook and the version this run started with. */
    playbookId: string;
    version: number;
    /** What the assistant asks during the run takes only the answers it lists. Absent: the person's own words too. */
    listedOnly?: boolean;
    steps: ChatPlaybookStep[];
    /** Opens the same command in OpenFrame, where its tools are. Present when this chat only explains its steps. */
    openUrl?: string;
  };
}

/**
 * THE id of a plan's part: its run's. A server may give each answer's plan an id of its own (the hub does, one stored card
 * per answer), so every reader of a plan settles it here, and an answer that goes on with a run moves its one plan. An old
 * card names no run and keeps the id it came with.
 */
export const playbookPlanId = (id: string, data: ChatPlaybookStepsPart['data']): string => data.runId ?? id;

/** The tool whose result, sent as the turn's answer, asks for what a playbook still misses (`{ text, form }`). */
export const PLAYBOOK_FORM_TOOL = 'get_playbook';

/** The tool OpenFrame's agent reports a run with. Its result is the run's progress, so it is never drawn as a tool. */
export const PLAYBOOK_STEP_TOOL = 'playbookStep';

const optionOf = (raw: unknown): ChatPlaybookOption | null => {
  if (!isRecord(raw) || typeof raw.value !== 'string' || typeof raw.label !== 'string') return null;
  const takes = isRecord(raw.takes) ? raw.takes : null;
  return {
    value: raw.value,
    label: raw.label,
    ...(takes && typeof takes.source === 'string' && typeof takes.noun === 'string'
      ? { takes: { source: takes.source, noun: takes.noun } }
      : {}),
  };
};
/** Values to pick, off the wire: one that is not a value with a label is left out. */
export const parsePlaybookOptions = (raw: unknown): ChatPlaybookOption[] =>
  Array.isArray(raw) ? raw.map(optionOf).filter((option): option is ChatPlaybookOption => option !== null) : [];
const textOf = (raw: unknown): string | undefined => (typeof raw === 'string' && raw.length > 0 ? raw : undefined);

function fieldOf(raw: unknown): ChatPlaybookField | null {
  if (!isRecord(raw) || typeof raw.name !== 'string' || typeof raw.question !== 'string') return null;
  const kind = PLAYBOOK_FIELD_KINDS.find(candidate => candidate === raw.kind);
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
    ...(raw.listedOnly === true ? { listedOnly: true } : {}),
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
  const tool = textOf(raw.tool);
  return {
    text: raw.text,
    state: PLAYBOOK_STEP_STATES.find(candidate => candidate === raw.state) ?? 'todo',
    ...(tool ? { tool } : {}),
  };
}

/** The schemes a run's "open it" link may use: the web, and the OpenFrame desktop app's own (`aiPlaybookLink`). */
const OPEN_URL_SCHEMES = ['https:', 'http:', `${OPENFRAME_APP_SCHEME}:`];

/** A run's "open it" link, kept only when it goes to the web, to the OpenFrame app or to a path on this site. The part is
 *  model output, and the link becomes an anchor's href, so a `javascript:` or `data:` value is dropped here. */
function openUrlOf(raw: unknown): string | undefined {
  const text = textOf(raw)?.trim();
  if (!text || UNSAFE_URL_CHARS.test(text)) return undefined;
  if (text.startsWith('/')) return isSameOriginPath(text) ? text : undefined;
  try {
    const url = new URL(text);
    if (!OPEN_URL_SCHEMES.includes(url.protocol)) return undefined;
    if ((url.protocol === 'https:' || url.protocol === 'http:') && !url.hostname) return undefined;
    return text;
  } catch {
    return undefined;
  }
}

/** A run's progress off the wire or out of a stored row; null when it is not one. */
export function parsePlaybookSteps(raw: unknown): ChatPlaybookStepsPart['data'] | null {
  if (!isRecord(raw) || typeof raw.ref !== 'string' || typeof raw.title !== 'string' || !Array.isArray(raw.steps))
    return null;
  const steps = raw.steps.map(stepOf).filter((step): step is ChatPlaybookStep => step !== null);
  if (steps.length === 0) return null;
  const openUrl = openUrlOf(raw.openUrl);
  const summary = textOf(raw.summary);
  const runId = textOf(raw.runId);
  return {
    ref: raw.ref,
    title: raw.title,
    ...(summary ? { summary } : {}),
    ...(runId ? { runId } : {}),
    playbookId: textOf(raw.playbookId) ?? '',
    version: typeof raw.version === 'number' ? raw.version : 1,
    ...(raw.listedOnly === true ? { listedOnly: true } : {}),
    steps,
    ...(openUrl ? { openUrl } : {}),
  };
}
