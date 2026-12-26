import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import { SecurityStoryCover } from '../components/shared/security-story/security-story-cover';

/**
 * A story's cover in its square places: `card` (72 pixels), `stage` (150) and `story` (up to 320). The picture is never
 * packaged here: the server draws one for each story with AI and names it in the story's `coverUrl`. Paste a published
 * story's address into `story` to see it; without one, or when it fails to load, the icon of the story's kind stands in.
 */
const meta = {
  title: 'Security story/SecurityStoryCover',
  component: SecurityStoryCover,
  tags: ['autodocs'],
  args: { story: { coverUrl: null, kind: 'weakness', title: 'Attackers read files on map servers' } },
  render: args => (
    <div className="flex flex-wrap items-end gap-6">
      {(['card', 'stage', 'story'] as const).map(variant => (
        <div key={variant} className={variant === 'story' ? 'w-[320px]' : undefined}>
          <SecurityStoryCover {...args} variant={variant} />
        </div>
      ))}
    </div>
  ),
} satisfies Meta<typeof SecurityStoryCover>;

export default meta;
type Story = StoryObj<typeof meta>;

/** No cover yet, or one that failed to load. */
export const WithoutACover: Story = {};

export const Loading: Story = { args: { loading: true } };
