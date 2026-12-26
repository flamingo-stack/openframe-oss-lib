import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import { PageTitleHeader } from '../components/layout/page-title-header';

/**
 * The top of a page that sits under others: breadcrumbs, the page's title with the accent full stop, one line. Use it
 * instead of a back link over a title (Figma "OpenSec site", `site/page-title`).
 */
const meta = {
  title: 'Layout/PageTitleHeader',
  component: PageTitleHeader,
  tags: ['autodocs'],
  args: {
    parents: [{ label: 'Home', href: '#home' }],
    current: 'Contact',
    title: 'Contact OpenSec',
    line: 'Questions, corrections or a story we missed. We usually answer within a day.',
  },
} satisfies Meta<typeof PageTitleHeader>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = {};

/** A person's page under a list: the trail has two levels above it. */
export const Nested: Story = {
  args: {
    parents: [
      { label: 'Home', href: '#home' },
      { label: 'Authors', href: '#authors' },
    ],
    current: 'Ada Lovelace',
    title: 'Ada Lovelace',
    line: 'Head of Research at Analytical Engines. Wrote the first program for a machine that was never finished.',
  },
};

/** A long name and a long line on a phone: both wrap, and the trail shortens instead of overflowing. */
export const LongOnAPhone: Story = {
  args: {
    parents: [
      { label: 'Home', href: '#home' },
      { label: 'Stories', href: '#stories' },
      { label: 'GeoServer, map-sharing software', href: '#story' },
    ],
    current: 'How the assistant fixes it',
    title: 'How the assistant fixes GeoServer-Enterprise-Mapping-Platform',
    line: 'Three examples of what you can ask and what it does. It checks every computer, says what it would change and waits for your OK.',
  },
  decorators: [
    Story => (
      <div className="w-[358px]">
        <Story />
      </div>
    ),
  ],
};

/** The name, title and line are still read. */
export const Loading: Story = { args: { loading: true } };
