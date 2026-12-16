import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import { type KnowledgeBaseRow, KnowledgeBaseTableBody } from '../components/features/knowledge-base';

/** One level of a client's knowledge base: two folders, then the articles (one still a draft). */
const ITEMS: KnowledgeBaseRow[] = [
  { id: 'kb-folder-onboarding', type: 'FOLDER', name: 'Onboarding' },
  { id: 'kb-folder-network', type: 'FOLDER', name: 'Network and Wi-Fi' },
  {
    id: 'kb-new-laptop',
    type: 'ARTICLE',
    name: 'New laptop runbook',
    status: 'PUBLISHED',
    summary: 'Enroll the laptop, turn on disk encryption, install the standard apps and hand it over.',
    createdAt: '2026-10-06T09:30:00Z',
    updatedAt: '2026-11-18T16:10:00Z',
  },
  {
    id: 'kb-password-reset',
    type: 'ARTICLE',
    name: 'Reset a password',
    status: 'PUBLISHED',
    summary: 'Confirm who is asking, reset the password and make the user enroll MFA again.',
    createdAt: '2026-09-22T14:05:00Z',
    updatedAt: '2026-11-02T08:45:00Z',
  },
  {
    id: 'kb-printers',
    type: 'ARTICLE',
    name: 'Add the office printers',
    status: 'DRAFT',
    summary: 'Front desk and second floor, with the same drivers as the reception PC.',
    createdAt: '2026-11-25T11:20:00Z',
  },
  {
    id: 'kb-vpn',
    type: 'ARTICLE',
    name: 'The VPN client does not connect',
    status: 'PUBLISHED',
    summary: 'Check the certificate, the account and the client version, in that order.',
    createdAt: '2026-08-14T10:00:00Z',
    updatedAt: '2026-12-01T13:30:00Z',
  },
];

const meta: Meta<typeof KnowledgeBaseTableBody> = {
  title: 'Features/KnowledgeBaseTable',
  component: KnowledgeBaseTableBody,
  parameters: { layout: 'fullscreen' },
  args: {
    items: ITEMS,
    totalCount: ITEMS.length,
    getHref: item => `#${item.id}`,
  },
  decorators: [
    Story => (
      <div className="ods-content-area bg-ods-bg p-[var(--spacing-system-l)]">
        <Story />
      </div>
    ),
  ],
};

export default meta;
type Story = StoryObj<typeof meta>;

/** The table as the Knowledge Base page shows it: name, created time, open in a new tab. */
export const Default: Story = {};

/** The narrow rendering: the name column only. */
export const Compact: Story = { args: { compact: true } };

/** The archive listing: the date column reads "Archived" and counts articles. */
export const Archive: Story = {
  args: {
    mode: 'archive',
    items: ITEMS.filter(item => item.type === 'ARTICLE')
      .slice(0, 3)
      .map(item => ({ ...item, status: 'ARCHIVED' })),
    totalCount: 3,
  },
};

/** Loading rows. */
export const Loading: Story = { args: { items: [], isLoading: true, skeletonRows: 5 } };
