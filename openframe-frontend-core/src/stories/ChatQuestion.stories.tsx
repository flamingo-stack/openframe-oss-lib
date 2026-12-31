import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import { AskDisplay } from '../components/chat/ask-display';

/** A question the assistant asks with answers to pick (Figma "openframe - mingo", 687:153561). */
const meta = {
  title: 'Chat/Question',
  component: AskDisplay,
  parameters: { layout: 'centered' },
  decorators: [
    Story => (
      <div className="w-[368px]">
        <Story />
      </div>
    ),
  ],
} satisfies Meta<typeof AskDisplay>;

export default meta;
type Story = StoryObj<typeof meta>;

const AREA = {
  question: 'In what area?',
  options: [{ label: 'Design' }, { label: 'Coding' }, { label: 'Vibe-coding' }, { label: 'Blogging' }],
};
const DEVICE = {
  question: 'Which computer?',
  options: [{ label: 'Front desk', description: 'Online now' }, { label: 'Meeting room' }],
};

export const Question: Story = { args: { cards: [AREA], onSelect: () => {} } };
export const TwoQuestions: Story = { args: { cards: [DEVICE, AREA], onSelect: () => {} } };
export const ListedAnswersOnly: Story = { args: { cards: [{ ...AREA, listedOnly: true }], onSelect: () => {} } };
export const Answered: Story = { args: { cards: [AREA] } };
