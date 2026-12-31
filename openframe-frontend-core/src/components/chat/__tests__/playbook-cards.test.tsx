import { fireEvent, render, screen } from '@testing-library/react';
import type { ReactNode } from 'react';
import { describe, expect, it, vi } from 'vitest';

import type { ChatPlaybookInputsPart, ChatPlaybookStepsPart } from '../../../chat-protocol/playbook';
import { type ChatRuntime, ChatRuntimeContext } from '../../../contexts/chat-runtime-context';
import { PlaybookInputsCard, playbookStartOf } from '../playbook-inputs-card';
import { PlaybookStepsCard } from '../playbook-steps-card';

/** A card that offers a link opens it through the host's navigation. */
const RUNTIME = { endpoints: {}, navigation: { mode: 'host' } } as unknown as ChatRuntime;
const withRuntime = {
  wrapper: ({ children }: { children: ReactNode }) => (
    <ChatRuntimeContext.Provider value={RUNTIME}>{children}</ChatRuntimeContext.Provider>
  ),
};

const FORM: ChatPlaybookInputsPart['data'] = {
  ref: '/release-email',
  title: 'Release email',
  fields: [
    {
      name: '$record',
      question: 'Which release?',
      kind: 'record',
      required: true,
      value: { value: 'v1.9.0', label: 'Version 1.9' },
      from: 'command',
    },
    {
      name: 'audience',
      question: 'Who is it for?',
      kind: 'choice',
      required: true,
      options: [
        { value: 'customers', label: 'Customers' },
        { value: 'staff', label: 'Staff' },
      ],
    },
    { name: 'note', question: 'Anything to add?', kind: 'text', required: false },
  ],
};

describe('PlaybookInputsCard', () => {
  it('starts only once every required answer is there, and sends its title and the answers in words', () => {
    const onStart = vi.fn();
    render(<PlaybookInputsCard data={FORM} onStart={onStart} />);
    expect(screen.getByText('From the command')).toBeInTheDocument();
    const start = screen.getByRole('button', { name: 'Start' });
    expect(start).toBeDisabled();

    const choice = screen.getByRole('button', { name: 'Customers' });
    fireEvent.click(choice);
    expect(choice).toHaveAttribute('aria-pressed', 'true');
    fireEvent.click(start);
    expect(onStart).toHaveBeenCalledWith('Release email\nWhich release? Version 1.9\nWho is it for? Customers', {
      ref: '/release-email v1.9.0',
      inputs: { audience: 'customers' },
    });
  });

  it('is read only once the conversation moved on', () => {
    render(<PlaybookInputsCard data={FORM} />);
    expect(screen.queryByRole('button', { name: 'Start' })).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Staff' }));
    expect(screen.getByRole('button', { name: 'Staff' })).toHaveAttribute('aria-pressed', 'false');
  });

  it('says a filled-in answer was cleared, and starts the way it was asked for', () => {
    const note = { name: 'note', question: 'Note?', kind: 'text' as const, required: false };
    const data = {
      ref: '/x',
      title: 'T',
      start: 'chip' as const,
      fields: [{ ...note, value: { value: 'a', label: 'a' } }],
    };
    expect(playbookStartOf(data, { note: [] }).request).toEqual({ ref: '/x', start: 'chip', inputs: { note: '' } });
    expect(playbookStartOf({ ...data, fields: [note] }, { note: [] }).request).toEqual({ ref: '/x', start: 'chip' });
  });

  it('writes a record of OpenFrame as its link, which the chat draws', () => {
    const link = '[ACME-LT-042](record://device/d-1)';
    const device = { ...FORM.fields[0], question: 'Which device?', value: undefined };
    const { text, request } = playbookStartOf(
      { ref: '/disk-scan', title: 'Disk scan', fields: [device] },
      { $record: [{ value: link, label: 'ACME-LT-042' }] },
    );
    expect(text).toBe(`Disk scan\nWhich device? ${link}`);
    expect(request.ref).toBe(`/disk-scan ${link}`);
  });

  it('answers under the command it was asked by, a playbook of a group included', () => {
    const data = { ref: '/devices disk-scan', title: 'Disk scan', start: 'chip' as const, fields: [FORM.fields[0]] };
    const picked = { $record: [{ value: 'v1.9.0', label: 'Version 1.9' }] };
    expect(playbookStartOf(data, picked).request).toEqual({ ref: '/devices disk-scan v1.9.0', start: 'chip' });
    expect(playbookStartOf({ ...data, fields: [] }, {}).request).toEqual({ ref: '/devices disk-scan', start: 'chip' });
  });

  it("sends no record once the form's record was cleared", () => {
    const record = { ...FORM.fields[0], required: false };
    const data = { ...FORM, fields: [record] };
    expect(playbookStartOf(data, { $record: [] }).request).toEqual({ ref: '/release-email' });
  });

  it('keeps the record typed after the command, and joins several picks', () => {
    expect(
      playbookStartOf(
        {
          ref: '/opensec sharepoint-toolshell',
          title: 'T',
          fields: [{ name: 'sites', question: 'Which sites?', kind: 'choice', many: true, required: true }],
        },
        {
          sites: [
            { value: 'a', label: 'A' },
            { value: 'b', label: 'B' },
          ],
        },
      ),
    ).toEqual({
      text: 'T\nWhich sites? A, B',
      request: { ref: '/opensec sharepoint-toolshell', inputs: { sites: 'a, b' } },
    });
  });
});

describe('PlaybookStepsCard', () => {
  it('says a run the person ended was stopped, where they stopped it, and never that it failed', () => {
    render(
      <PlaybookStepsCard
        data={{
          ref: '/patch',
          title: 'Patch',
          playbookId: 'p',
          version: 1,
          steps: [
            { text: 'Find', state: 'done' },
            { text: 'Install', state: 'stopped' },
            { text: 'Report', state: 'stopped' },
          ],
        }}
      />,
    );
    expect(screen.getAllByText('Stopped')).toHaveLength(2);
    expect(screen.queryByText('Failed')).toBeNull();
    expect(screen.getByText('Stopped at step 2 of 3')).toBeInTheDocument();
    expect(screen.queryByRole('button')).toBeNull();
  });

  const run = (steps: ChatPlaybookStepsPart['data']['steps'], openUrl?: string): ChatPlaybookStepsPart['data'] => ({
    ref: '/disk-cleanup',
    title: 'Disk cleanup',
    playbookId: 'p1',
    version: 1,
    steps,
    openUrl,
  });

  it('says that a step waits for an answer, and offers no OK of its own', () => {
    render(
      <PlaybookStepsCard
        data={run([
          { text: 'Check', state: 'done' },
          { text: 'Clean', state: 'waiting' },
        ])}
      />,
    );
    expect(screen.getByRole('status')).toHaveTextContent('Step 2 of 2');
    expect(screen.getByText('Waits for an answer')).toBeInTheDocument();
    expect(screen.queryByRole('button')).toBeNull();
  });

  it.each([
    ['failed', 'Failed at step 1 of 3'],
    ['done', 'Ended at step 2 of 3'],
    ['waiting', 'Step 1 of 3'],
  ] as const)('a run nothing works on any more, its first step %s, says "%s"', (state, words) => {
    const steps = run([
      { text: 'Find', state },
      { text: 'Compare', state: 'todo' },
      { text: 'Report', state: 'todo' },
    ]);
    const { rerender } = render(<PlaybookStepsCard data={steps} liveness="ended" />);
    expect(screen.getByRole('status')).toHaveTextContent(new RegExp(`^${words}$`));
    rerender(<PlaybookStepsCard data={steps} liveness="running" />);
    expect(screen.getByRole('status')).toHaveTextContent(/^Step \d of 3$/);
  });

  it('says what the run is about before its steps, when it is written', () => {
    const about = 'Attackers use ARTEX to break into Microsoft IIS.';
    const { rerender } = render(
      <PlaybookStepsCard data={{ ...run([{ text: 'Find', state: 'todo' }]), summary: about }} />,
    );
    expect(screen.getByText(about)).toBeInTheDocument();
    rerender(<PlaybookStepsCard data={run([{ text: 'Find', state: 'todo' }])} />);
    expect(screen.queryByText(about)).toBeNull();
  });

  it('never shows an explained step as done, and offers OpenFrame', () => {
    render(
      <PlaybookStepsCard
        data={run(
          [{ text: 'Find the servers', state: 'explained' }],
          'https://hub.openframe.ai/open/ai/playbook?name=%2Fopensec%20a',
        )}
      />,
      withRuntime,
    );
    expect(screen.getByText('Explained, not done here')).toBeInTheDocument();
    expect(screen.queryByText('Done')).toBeNull();
    expect(screen.getByRole('link', { name: 'Open it in OpenFrame' })).toHaveAttribute(
      'href',
      'https://hub.openframe.ai/open/ai/playbook?name=%2Fopensec%20a',
    );
  });

  it('names no product for a link that does not open OpenFrame', () => {
    render(
      <PlaybookStepsCard data={run([{ text: 'Read it', state: 'done' }], 'https://example.com/run/1')} />,
      withRuntime,
    );
    expect(screen.getByRole('link', { name: 'Open it' })).toHaveAttribute('href', 'https://example.com/run/1');
  });

  it.each(['hub.openframe.miami', 'hub.qa.openframe.build', 'www.flamingo.run'])(
    'names OpenFrame for an open link on %s',
    host => {
      const link = `https://${host}/open/ticket/view?id=7`;
      render(<PlaybookStepsCard data={run([{ text: 'Read it', state: 'done' }], link)} />);
      expect(screen.getByRole('link', { name: 'Open it in OpenFrame' })).toHaveAttribute('href', link);
    },
  );

  it('offers the link where the chat has no runtime to follow it with (Fae)', () => {
    const link = 'https://hub.openframe.ai/open/ticket/view?id=7';
    render(<PlaybookStepsCard data={run([{ text: 'Read it', state: 'done' }], link)} />);
    const opened = screen.getByRole('link', { name: 'Open it in OpenFrame' });
    expect(opened).toHaveAttribute('href', link);
    expect(opened).toHaveAttribute('target', '_blank');
  });

  it('names OpenFrame for its own site', () => {
    render(
      <PlaybookStepsCard data={run([{ text: 'Read it', state: 'done' }], 'https://openframe.ai/ai')} />,
      withRuntime,
    );
    expect(screen.getByRole('link', { name: 'Open it in OpenFrame' })).toBeInTheDocument();
  });
});
