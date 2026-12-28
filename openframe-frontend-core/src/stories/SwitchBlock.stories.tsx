import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import { useState } from 'react';
import { SwitchBlock } from '../components/ui/switch-block';

const meta = {
  title: 'UI/SwitchBlock',
  component: SwitchBlock,
  parameters: {
    docs: { description: { component: 'A setting that is on or off: a switch with its label and one line under it.' } },
  },
  args: {
    label: 'Weekly recap',
    description: 'What to do this week and what to keep an eye on.',
    checked: true,
    onCheckedChange: () => undefined,
  },
} satisfies Meta<typeof SwitchBlock>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Toggles: Story = {
  render: args => {
    const [checked, setChecked] = useState(args.checked);
    return <SwitchBlock {...args} checked={checked} onCheckedChange={setChecked} />;
  },
};
export const Disabled: Story = { args: { disabled: true } };
export const Loading: Story = { args: { loading: true } };
