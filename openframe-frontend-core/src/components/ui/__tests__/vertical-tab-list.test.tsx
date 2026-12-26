import { fireEvent, render, screen, within } from '@testing-library/react';
import { useState } from 'react';
import { describe, expect, it } from 'vitest';
import { type TabItem, TabNavigation } from '../tab-navigation';
import { verticalTabId } from '../vertical-tab-list';

const TABS: TabItem[] = [
  { id: 'a', label: 'The first story' },
  { id: 'b', label: 'The second story' },
  { id: 'c', label: 'The third story' },
];

function Stage({ tabs = TABS }: { tabs?: TabItem[] }) {
  const [open, setOpen] = useState('a');
  return (
    <>
      <TabNavigation
        orientation="vertical"
        label="Top stories"
        panelId="panel"
        tabs={tabs}
        activeTab={open}
        onTabChange={setOpen}
      />
      <div id="panel" role="tabpanel" aria-labelledby={verticalTabId('panel', open)}>
        {open}
      </div>
    </>
  );
}
const opened = () => screen.getByRole('tab', { selected: true });

describe('TabNavigation, vertical', () => {
  it('is a named tab list whose open tab names the panel', () => {
    render(<Stage />);
    expect(screen.getByRole('tablist', { name: 'Top stories' })).toHaveAttribute('aria-orientation', 'vertical');
    expect(screen.getByRole('tabpanel', { name: 'The first story' })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('tab', { name: 'The third story' }));
    expect(screen.getByRole('tabpanel', { name: 'The third story' })).toHaveTextContent('c');
  });

  it('is one stop for the keyboard, and the arrows, Home and End open the row they reach', () => {
    render(<Stage />);
    expect(screen.getAllByRole('tab').map(tab => tab.tabIndex)).toEqual([0, -1, -1]);
    opened().focus();
    const press = (key: string) => {
      fireEvent.keyDown(opened(), { key });
      expect(opened()).toHaveFocus();
      expect(opened().tabIndex).toBe(0);
      return opened().textContent;
    };
    expect(press('ArrowDown')).toBe('The second story');
    expect(press('End')).toBe('The third story');
    expect(press('ArrowDown')).toBe('The first story');
    expect(press('ArrowUp')).toBe('The third story');
    expect(press('Home')).toBe('The first story');
  });

  it('shows the time of the open row alone, paused with the clock it follows', () => {
    const { rerender } = render(
      <TabNavigation
        orientation="vertical"
        tabs={TABS}
        activeTab="b"
        autoAdvance={{ durationMs: 12000, playing: true }}
      />,
    );
    const line = () => within(opened()).getByTestId('auto-advance');
    expect(screen.getAllByTestId('auto-advance')).toHaveLength(1);
    expect(line()).toHaveStyle({ animationDuration: '12000ms', animationPlayState: 'running' });
    rerender(
      <TabNavigation
        orientation="vertical"
        tabs={TABS}
        activeTab="b"
        autoAdvance={{ durationMs: 12000, playing: false }}
      />,
    );
    expect(line()).toHaveStyle({ animationPlayState: 'paused' });
  });

  it('is also a list of links where the tabs have pages of their own, the open one lit and timed there too', () => {
    render(
      <TabNavigation
        orientation="vertical"
        label="Top stories"
        activeTab="b"
        tabs={TABS.map(tab => ({ ...tab, href: `/stories/${tab.id}` }))}
        autoAdvance={{ durationMs: 12000, playing: true }}
      />,
    );
    const links = within(screen.getByRole('navigation', { name: 'Top stories' })).getAllByRole('link');
    expect(links.map(link => link.getAttribute('href'))).toEqual(['/stories/a', '/stories/b', '/stories/c']);
    expect(links.map(link => link.dataset.state)).toEqual([undefined, 'active', undefined]);
    expect(links.map(link => within(link).queryAllByTestId('auto-advance').length)).toEqual([0, 1, 0]);
  });

  it('offers nothing to press while its tabs are read', () => {
    render(<TabNavigation orientation="vertical" tabs={TABS} loading skeletonCount={3} />);
    expect(screen.queryByRole('tab')).toBeNull();
    expect(screen.queryByText('The first story')).toBeNull();
  });
});
