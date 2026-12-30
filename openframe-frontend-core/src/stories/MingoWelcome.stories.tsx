import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import { AgentMark } from '../components/agent-mark';
import { MingoWelcome } from '../components/chat/mingo-welcome';

const QUICK_ACTIONS = [
  { id: 'weekly', label: 'Weekly log summary', prompt: 'Summarize last week of device logs' },
  { id: 'patches', label: 'Pending patches', description: 'Lists the devices that still miss an update' },
  { id: 'disk', label: 'Free up disk space', description: 'Finds what fills a disk and clears what is safe to delete' },
  {
    id: 'story',
    label: 'Fix a security story',
    description: 'Checks your devices for a published threat and fixes them',
  },
  { id: 'ticket', label: 'Open a ticket', description: 'Files a ticket for a customer' },
  { id: 'offline', label: 'Offline devices', description: 'Lists devices that stopped reporting' },
];

const meta: Meta<typeof MingoWelcome> = {
  title: 'Chat/MingoWelcome',
  component: MingoWelcome,
  parameters: {
    layout: 'centered',
    docs: {
      description: {
        component:
          'Figma node `113:69208`. A new chat, on every host: the assistant, its greeting, what to start with on this page, and the other quick actions in one row over the composer.',
      },
    },
  },
  decorators: [
    (Story, { parameters }) => (
      <div
        style={{ width: parameters.panelWidth ?? 440 }}
        className="flex h-[760px] flex-col overflow-hidden rounded-md border border-ods-border bg-ods-bg px-5 py-4"
      >
        <Story />
      </div>
    ),
  ],
  args: { quickActions: QUICK_ACTIONS },
};

export default meta;
type Story = StoryObj<typeof MingoWelcome>;

export const Default: Story = {};

/** Two columns where each has room for a sentence. */
export const Wide: Story = { parameters: { panelWidth: 820 } };

/** The assistant and its quick actions are still read. */
export const Loading: Story = { args: { loading: true, quickActions: [], quickActionsLoading: true } };

/** Another assistant's own name, icon and greeting. */
export const OwnIdentity: Story = {
  args: {
    title: "Hey, I'm Fae",
    mark: <AgentMark agent="fae" className="h-12 w-12" />,
    subtitle: 'Ask me about your computer.',
  },
};
