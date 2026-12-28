import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import { fn } from 'storybook/test';
import { SideMenu } from '../components/navigation/side-menu';

const meta = {
  title: 'Navigation/SideMenu',
  component: SideMenu,
  parameters: {
    docs: {
      description: {
        component:
          'The menu beside a settings-like page whose sections are pages of their own: a column of icon and label, ' +
          'one row of labels on a narrow area.',
      },
    },
  },
  args: {
    label: 'Profile',
    activeId: 'profile',
    items: [
      { id: 'profile', label: 'Profile', href: '#profile', iconName: 'user' },
      { id: 'recap', label: 'Email & recap', href: '#recap', iconName: 'email' },
      { id: 'api', label: 'API & MCP', href: '#api', iconName: 'key' },
    ],
    actions: [{ id: 'sign-out', label: 'Sign out', iconName: 'logout', onSelect: fn() }],
  },
} satisfies Meta<typeof SideMenu>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Column: Story = {};

/** A phone's width: labels only, in one row that scrolls sideways. */
export const Narrow: Story = {
  decorators: [
    Story => (
      <div className="ods-content-area w-[360px]">
        <Story />
      </div>
    ),
  ],
};
