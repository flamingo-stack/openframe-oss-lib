import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import { useState } from 'react';
import { LoadingScope } from '../components/ui/loading-scope';
import { type FilterChipData, SearchInput } from '../components/ui/search-input';

const meta: Meta<typeof SearchInput> = {
  title: 'UI/SearchInput',
  component: SearchInput,
};

export default meta;
type Story = StoryObj<typeof SearchInput>;

const TAGS: FilterChipData[] = [{ id: 'backup', label: 'Backup', variant: 'tag' }];

/** Only the magnifier until it is used; it stays open while it holds text. */
export const Collapsible: Story = {
  render: function Render() {
    const [value, setValue] = useState('');
    return <SearchInput collapsible showDropdown={false} placeholder="Search" value={value} onChange={setValue} />;
  },
};

/** A filter that is on keeps it open. */
export const CollapsibleWithAFilter: Story = {
  args: { collapsible: true, showDropdown: false, placeholder: 'Search', filterChips: TAGS },
};

/** While the page loads: the same box, closed, and open where a filter is on. */
export const CollapsibleLoading: Story = {
  render: () => (
    <LoadingScope className="flex flex-col gap-[var(--spacing-system-mf)]">
      <SearchInput collapsible placeholder="Search" />
      <SearchInput collapsible placeholder="Search" filterChips={TAGS.map(tag => ({ ...tag, loading: true }))} />
    </LoadingScope>
  ),
};
