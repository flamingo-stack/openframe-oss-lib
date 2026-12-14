/** The playbook wire as the hub serves it (`playbook-wire.json`), held to what this package reads and says. */
import { describe, expect, it } from 'vitest';

import { readPlaybookWire } from '../__fixtures__/hub-contracts';
import {
  PLAYBOOK_ANSWER_ORIGINS,
  PLAYBOOK_APPROVERS,
  PLAYBOOK_FORM_TOOL,
  PLAYBOOK_RECORD_FIELD,
  PLAYBOOK_SETTLED_STATES,
  PLAYBOOK_STARTS,
  PLAYBOOK_STEP_STATES,
  PLAYBOOK_WIRE_LIMITS,
  parsePlaybookInputs,
  parsePlaybookSteps,
  readPlaybookCommand,
} from '../playbook';

const WIRE = await readPlaybookWire();

describe.skipIf(!WIRE)('the served playbook wire', () => {
  it('states the vocabulary this package knows', () => {
    expect(WIRE).toMatchObject({
      limits: PLAYBOOK_WIRE_LIMITS,
      starts: PLAYBOOK_STARTS,
      approvers: PLAYBOOK_APPROVERS,
      answerOrigins: PLAYBOOK_ANSWER_ORIGINS,
      stepStates: PLAYBOOK_STEP_STATES,
      settledStates: PLAYBOOK_SETTLED_STATES,
      recordField: PLAYBOOK_RECORD_FIELD,
      tools: { form: PLAYBOOK_FORM_TOOL },
    });
  });

  it.each(WIRE?.commands ?? [])('reads $text', ({ text, name, typed }) => {
    expect(readPlaybookCommand(text)).toEqual(name === null ? null : { name, typed });
  });

  it('reads its run and its question whole', () => {
    expect(parsePlaybookSteps(WIRE?.run)).toEqual(WIRE?.run);
    expect(parsePlaybookInputs(WIRE?.ask.form)).toEqual(WIRE?.ask.form);
  });
});

describe('a typed command', () => {
  it('is its name and the text after it, and nothing else is one', () => {
    expect(readPlaybookCommand('/opensec geo server')).toEqual({ name: 'opensec', typed: 'geo server' });
    expect(readPlaybookCommand('/opensec')).toEqual({ name: 'opensec', typed: null });
    expect(readPlaybookCommand('/var/log is full')).toBeNull();
  });
});
