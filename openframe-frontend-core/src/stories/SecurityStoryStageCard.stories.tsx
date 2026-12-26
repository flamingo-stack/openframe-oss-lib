import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import { STORY } from '../components/shared/security-story/__tests__/fixtures';
import { SecurityStoryStageCard } from '../components/shared/security-story/security-story-stage-card';

/**
 * The open story of a home page's stage, the next stories' cards standing behind it. It is beside a vertical
 * `TabNavigation` whose tabs change it, and one height for every story.
 */
const meta = {
  title: 'Security story/SecurityStoryStageCard',
  component: SecurityStoryStageCard,
  tags: ['autodocs'],
  args: { story: STORY, next: ['Azure API Management under attack', "Microsoft's December update"] },
  decorators: [
    Story => (
      <div className="max-w-[820px]">
        <Story />
      </div>
    ),
  ],
} satisfies Meta<typeof SecurityStoryStageCard>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = {};

/** The last story: nothing comes after it, and the card stays where it was. */
export const NothingBehind: Story = { args: { next: [] } };

export const Loading: Story = { args: { loading: true } };
