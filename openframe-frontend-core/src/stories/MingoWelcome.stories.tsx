import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import { AgentMark } from '../components/agent-mark';
import { MingoWelcome } from '../components/chat/mingo-welcome';

const QUICK_ACTIONS = [
  { id: 'weekly', label: 'Weekly Log Summary' },
  { id: 'patches', label: 'Pending patches' },
];

const meta: Meta<typeof MingoWelcome> = {
  title: 'Chat/MingoWelcome',
  component: MingoWelcome,
  parameters: {
    layout: 'centered',
    docs: {
      description: {
        component:
          'Figma node `113:69208`. A new chat, on every host: the assistant, its greeting, and one row of quick actions over the composer.',
      },
    },
  },
  decorators: [
    Story => (
      <div className="flex h-[760px] w-[440px] flex-col overflow-hidden rounded-md border border-ods-border bg-ods-bg px-5 py-4">
        <Story />
      </div>
    ),
  ],
  args: { quickActions: QUICK_ACTIONS },
};

export default meta;
type Story = StoryObj<typeof MingoWelcome>;

export const Default: Story = {};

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
