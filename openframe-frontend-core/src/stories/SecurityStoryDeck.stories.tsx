import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import { useState } from 'react';
import { STORY } from '../components/shared/security-story/__tests__/fixtures';
import { SecurityStoryDeck } from '../components/shared/security-story/security-story-deck';

const STORIES = [
  'GeoServer servers under attack',
  'Azure API Management under attack',
  "Microsoft's December update",
  'mailcow email servers under attack',
  'Halo2Shell hits HaloPSA',
].map((shortTitle, i) => ({ ...STORY, slug: `story-${i}`, title: `${shortTitle}: ${STORY.title}`, shortTitle }));

/**
 * A home page's hottest stories as a deck: press an edge behind to bring its story to the front. It is beside a vertical
 * `TabNavigation` whose tabs change it, and one height for every story.
 */
const meta = {
  title: 'Security story/SecurityStoryDeck',
  component: SecurityStoryDeck,
  tags: ['autodocs'],
  args: { stories: STORIES },
  render: function Deck(args) {
    const [index, setIndex] = useState(0);
    return <SecurityStoryDeck {...args} index={index} onSelect={setIndex} />;
  },
} satisfies Meta<typeof SecurityStoryDeck>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = {
  decorators: [
    Story => (
      <div className="max-w-[820px]">
        <Story />
      </div>
    ),
  ],
};

/** A phone's width: a smaller cover, no key points, the actions one under the other. */
export const Narrow: Story = {
  decorators: [
    Story => (
      <div className="max-w-[342px]">
        <Story />
      </div>
    ),
  ],
};

export const Loading: Story = { args: { loading: true, skeletonCount: STORIES.length } };
