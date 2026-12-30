import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { CommandBox, type CommandBoxProps } from '../components/features/command-box';
import { LoadingScope } from '../components/ui/loading-scope';

/** The line count of each bar of one type step a box draws, in the order of the widths they are shown at. */
function barsOf(box: ParentNode, type: 'code' | 'h4'): number[] {
  return [...box.querySelectorAll(`[aria-hidden="true"].text-${type}`)].map(bar => bar.children.length);
}

function commandBars(props: Partial<CommandBoxProps>): number[] {
  const { container, unmount } = render(<CommandBox command="" loading onCopy={() => {}} {...props} />);
  const bars = barsOf(container, 'code');
  unmount();
  return bars;
}

describe('CommandBox while its command is read', () => {
  it('draws two lines when the host states no length', () => {
    expect(commandBars({})).toEqual([2]);
  });

  it('holds the lines of the text the host gives, unseen and out of reach', () => {
    const { container, unmount } = render(
      <CommandBox command="" loading={{ active: true, command: 'install --key 0000' }} onCopy={() => {}} />,
    );
    const held = screen.getByText('install --key 0000');

    expect(barsOf(container, 'code')).toEqual([]);
    expect(held).toHaveClass('text-transparent', 'select-none');
    expect(held).toHaveAttribute('aria-hidden');
    unmount();
  });

  it('keeps the box’s own height over that text: a clamped command is as tall as its clamp', () => {
    expect(commandBars({ maxLines: 1, loading: { active: true, command: 'install --key 0000' } })).toEqual([1]);
    expect(screen.queryByText('install --key 0000')).toBeNull();
  });

  it('holds that text in a loading scope too, whose wait the host does not state', () => {
    render(
      <LoadingScope>
        <CommandBox command="" loading={{ active: false, command: 'install --key 0000' }} />
      </LoadingScope>,
    );
    expect(screen.getByText('install --key 0000')).toHaveClass('text-transparent');
  });

  it('never draws the stand-in once the command is read', () => {
    render(<CommandBox command="install --key real" loading={{ active: false, command: 'install --key 0000' }} />);
    expect(screen.getByText('install --key real')).toBeInTheDocument();
    expect(screen.queryByText('install --key 0000')).toBeNull();
  });

  it('draws a bar for a title read with the command, and the title itself once the host knows it', () => {
    const { container, rerender } = render(<CommandBox command="" loading={{ active: true, title: true }} />);
    expect(barsOf(container, 'h4')).toEqual([1]);

    rerender(<CommandBox command="" loading={{ active: true, title: true }} title="Homebrew" />);
    expect(barsOf(container, 'h4')).toEqual([]);
    expect(container.textContent).toContain('Homebrew');
  });
});
