import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import { AgentIdentityProvider } from '../components/agent-identity';
import { MingoLink } from '../components/mingo-link';
import { seeHowAgentFixesLabel } from '../utils/security-story-copy';

/** What a host's server answers for the assistant (`AgentIdentityProvider` reads it there); Storybook has no server. */
const IDENTITIES = { mingo: { name: 'mingo', agentName: 'Mingo' } };

/**
 * The quiet way to Mingo: its mark and words in its own colour, on any site (Figma "OpenSec site", "See how Mingo fixes
 * it"). The name and the mark come from the assistant's identity.
 */
const meta = {
  title: 'Navigation/MingoLink',
  component: MingoLink,
  tags: ['autodocs'],
  args: { href: '/stories/a/fix', children: seeHowAgentFixesLabel },
  decorators: [
    Story => (
      <AgentIdentityProvider icons={IDENTITIES}>
        <Story />
      </AgentIdentityProvider>
    ),
  ],
} satisfies Meta<typeof MingoLink>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Link: Story = {};

/** With `onClick` and no address it is a button (the Fix window's "Launch OpenFrame"). */
export const Button: Story = { args: { href: undefined, onClick: () => undefined, children: 'Launch OpenFrame' } };

/** The assistant's name is still read. */
export const Loading: Story = { args: { loading: true } };
