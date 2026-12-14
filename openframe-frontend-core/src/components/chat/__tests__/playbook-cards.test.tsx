import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import type { ChatPlaybookInputsPart, ChatPlaybookStepsPart } from '../../../chat-protocol/playbook';
import { PlaybookInputsCard, playbookStartOf } from '../playbook-inputs-card';
import { PlaybookStepsCard } from '../playbook-steps-card';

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
      from: 'page',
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
  it('starts only once every required answer is there, and sends the command with the record and the answers', () => {
    const onStart = vi.fn();
    render(<PlaybookInputsCard data={FORM} onStart={onStart} />);
    expect(screen.getByText('From this page')).toBeInTheDocument();
    const start = screen.getByRole('button', { name: 'Start' });
    expect(start).toBeDisabled();

    const choice = screen.getByRole('button', { name: 'Customers' });
    fireEvent.click(choice);
    expect(choice).toHaveAttribute('aria-pressed', 'true');
    fireEvent.click(start);
    expect(onStart).toHaveBeenCalledWith('/release-email v1.9.0\nWho is it for? Customers', {
      ref: '/release-email v1.9.0',
      start: 'record',
      inputs: { audience: 'customers' },
    });
  });

  it('is read only once the conversation moved on', () => {
    render(<PlaybookInputsCard data={FORM} />);
    expect(screen.queryByRole('button', { name: 'Start' })).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Staff' }));
    expect(screen.getByRole('button', { name: 'Staff' })).toHaveAttribute('aria-pressed', 'false');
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
      text: '/opensec sharepoint-toolshell\nWhich sites? A, B',
      request: { ref: '/opensec sharepoint-toolshell', start: 'record', inputs: { sites: 'a, b' } },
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
            { text: 'Install', state: 'stopped', approval: 'user' },
            { text: 'Report', state: 'stopped' },
          ],
        }}
        onAnswer={vi.fn()}
      />,
    );
    expect(screen.getAllByText('Stopped')).toHaveLength(2);
    expect(screen.queryByText('Failed')).toBeNull();
    expect(screen.getByText('Step 2 of 3')).toBeInTheDocument();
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

  it('stops on a waiting step and sends the answer in plain words', () => {
    const onAnswer = vi.fn();
    render(
      <PlaybookStepsCard
        data={run([
          { text: 'Check', state: 'done' },
          { text: 'Clean', state: 'waiting', approval: 'user' },
        ])}
        onAnswer={onAnswer}
      />,
    );
    expect(screen.getByRole('status')).toHaveTextContent('Step 2 of 2');
    expect(screen.getByText('Waits for your OK')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Yes, go on' }));
    expect(onAnswer).toHaveBeenLastCalledWith('Yes, go on with step 2.');
    fireEvent.click(screen.getByRole('button', { name: 'Stop here' }));
    expect(onAnswer).toHaveBeenLastCalledWith('Stop here, before step 2.');
  });

  it('does not answer for the admin, nor once the person has said something', () => {
    const waiting = (approval: 'admin' | 'user') => run([{ text: 'Clean', state: 'waiting', approval }]);
    const { rerender } = render(<PlaybookStepsCard data={waiting('admin')} onAnswer={vi.fn()} />);
    expect(screen.getByText("Waits for the IT admin's OK")).toBeInTheDocument();
    expect(screen.queryByRole('button')).toBeNull();
    rerender(<PlaybookStepsCard data={waiting('user')} />);
    expect(screen.queryByRole('button')).toBeNull();
  });

  it('never shows an explained step as done, and offers OpenFrame', () => {
    render(
      <PlaybookStepsCard
        data={run(
          [{ text: 'Find the servers', state: 'explained' }],
          'openframe-console://ai/playbook?name=%2Fopensec%20a',
        )}
      />,
    );
    expect(screen.getByText('Explained, not done here')).toBeInTheDocument();
    expect(screen.queryByText('Done')).toBeNull();
    expect(screen.getByRole('link', { name: 'Open it in OpenFrame' })).toHaveAttribute(
      'href',
      'openframe-console://ai/playbook?name=%2Fopensec%20a',
    );
  });
});
