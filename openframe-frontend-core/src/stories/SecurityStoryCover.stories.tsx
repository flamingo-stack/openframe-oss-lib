import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import { SecurityStoryCover } from '../components/shared/security-story/security-story-cover';

/** A cover as the server draws it: shapes on a transparent ground, `width` by `height`. */
const drawing = (width: number, height: number) =>
  `data:image/svg+xml,${encodeURIComponent(
    `<svg xmlns="http://www.w3.org/2000/svg" width="${width}" height="${height}" viewBox="0 0 ${width} ${height}"><g fill="gray"><rect x="${width * 0.12}" y="${height * 0.16}" width="${width * 0.62}" height="${height * 0.28}" rx="12"/><rect x="${width * 0.12}" y="${height * 0.52}" width="${width * 0.62}" height="${height * 0.28}" rx="12"/></g><circle cx="${width * 0.72}" cy="${height * 0.72}" r="${height * 0.16}" fill="orange"/></svg>`,
  )}`;
const TITLE = 'Attackers read files on map servers';

/**
 * A story's cover in its places. `card`, `stage` and `story` are the square ones (72, 150 and up to 320 pixels): the box
 * is the same with a picture, without one, and while the story is read.
 */
const meta = {
  title: 'Security story/SecurityStoryCover',
  component: SecurityStoryCover,
  tags: ['autodocs'],
  args: { story: { coverUrl: drawing(400, 400), kind: 'weakness', title: TITLE } },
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

export const Square: Story = {};

/** A cover drawn wide, as the ones published before square covers are: whole, inside the same square. */
export const WideDrawing: Story = {
  args: { story: { coverUrl: drawing(1600, 900), kind: 'weakness', title: TITLE } },
};

/** No cover yet, or one that failed to load: the icon of the story's kind. */
export const KindIcon: Story = { args: { story: { coverUrl: null, kind: 'supplier_breach', title: TITLE } } };

export const Loading: Story = { args: { loading: true } };
