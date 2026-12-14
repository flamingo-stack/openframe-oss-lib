import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import { PlaybookApprovalBar } from '../components/chat/playbook-approval-bar';
import { PlaybookInputsCard } from '../components/chat/playbook-inputs-card';
import { PlaybookStepsCard } from '../components/chat/playbook-steps-card';

const meta: Meta = {
  title: 'Chat/PlaybookCards',
  parameters: { layout: 'padded' },
  decorators: [
    Story => (
      <div className="flex max-w-ods-content-narrow flex-col gap-[var(--spacing-system-l)]">
        <Story />
      </div>
    ),
  ],
};
export default meta;
type Story = StoryObj;

const noop = () => {};

/** What a command still asks for: filled from the page, a choice, a text. Then the same form once the chat moved on. */
export const Inputs: Story = {
  render: () => {
    const data = {
      ref: '/release-email',
      title: 'Release email',
      fields: [
        {
          name: '$record',
          question: 'Which release?',
          kind: 'record' as const,
          required: true,
          options: [
            { value: 'v1.9.0', label: 'Version 1.9' },
            { value: 'v1.8.0', label: 'Version 1.8' },
          ],
          value: { value: 'v1.9.0', label: 'Version 1.9' },
          from: 'page' as const,
        },
        {
          name: 'audience',
          question: 'Who is it for?',
          kind: 'choice' as const,
          required: true,
          options: [
            { value: 'customers', label: 'Customers' },
            { value: 'prospects', label: 'Prospects' },
            { value: 'staff', label: 'Our own team' },
          ],
        },
        { name: 'note', question: 'Anything to add?', kind: 'text' as const, required: false },
      ],
    };
    return (
      <>
        <PlaybookInputsCard data={data} onStart={noop} />
        <PlaybookInputsCard data={data} />
      </>
    );
  },
};

/** A run that waits for an OK, and one a public chat can only explain. */
export const Steps: Story = {
  render: () => (
    <>
      <PlaybookStepsCard
        data={{
          ref: '/disk-cleanup ACME-LT-042',
          title: 'Disk cleanup on ACME-LT-042',
          playbookId: 'p1',
          version: 3,
          steps: [
            { text: 'Check which folders fill the disk', state: 'done', tool: 'OSQUERY' },
            { text: 'Delete temporary files and old updates', state: 'waiting', approval: 'user' },
            { text: 'Restart the device', state: 'todo', approval: 'admin' },
          ],
        }}
      />
      <PlaybookStepsCard
        data={{
          ref: '/opensec sharepoint-toolshell',
          title: 'Fix: attackers can take over SharePoint servers',
          playbookId: 'p2',
          version: 1,
          openUrl: 'openframe-console://ai/playbook?name=%2Fopensec%20sharepoint-toolshell',
          steps: [
            { text: 'Find every server that runs SharePoint', state: 'explained' },
            { text: 'Install the update on each one', state: 'doing' },
            { text: 'Check that nobody got in before', state: 'todo' },
          ],
        }}
      />
    </>
  ),
};

/** The question a waiting step asks, over the composer. */
export const WaitsForYourOk: Story = {
  render: () => (
    <PlaybookApprovalBar
      messages={[
        {
          id: 'a',
          role: 'assistant',
          parts: [
            {
              type: 'data-playbook-steps',
              id: 's',
              data: {
                ref: '/opensec drupal',
                title: 'Fix: attackers can take over Drupal sites',
                playbookId: 'p1',
                version: 1,
                steps: [
                  { text: 'Find every site that runs Drupal', state: 'done' },
                  {
                    text: 'Update each one to the fixed version, one site at a time, and say which could not be updated',
                    state: 'waiting',
                    approval: 'user',
                  },
                ],
              },
            },
          ],
        },
      ]}
      actions={{ continuePlaybook: noop }}
    />
  ),
};
