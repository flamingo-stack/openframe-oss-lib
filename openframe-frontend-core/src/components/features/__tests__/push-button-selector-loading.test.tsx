/* oxlint-disable testing-library/no-container, testing-library/no-node-access -- A selector's loading rows are the
 * height of its loaded ones: the contract is which boxes each aria-hidden row holds (an icon, one line of words or
 * two), which no `screen` query reaches. */
import { render } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { LoadingWhen } from '../../ui/loading-scope';
import { PushButtonSelector, type SelectableOption } from '../push-button-selector';

const sections = [
  { id: 'a', label: 'First' },
  { id: 'b', label: 'Second' },
];
const options: SelectableOption[] = [
  { id: '1', name: 'Name alone', section: 'a' },
  { id: '2', name: 'With words', description: 'What it does', section: 'b' },
  { id: '3', name: 'With an icon', icon: <svg />, section: 'b' },
  { id: '4', name: 'In no section' },
];

/** Every row's parts, in order: [icon boxes, text lines], which are what decides its height. */
const rowsOf = (loading: boolean) => {
  const { container, unmount } = render(
    <LoadingWhen loading={loading}>
      <PushButtonSelector options={options} sections={sections} selectedIds={[]} onSelectionChange={() => {}} />
    </LoadingWhen>,
  );
  const rows = [...container.querySelectorAll('[data-loading-item]')].map(row => {
    const lead = row.querySelector('.gap-3');
    return [(lead?.children.length ?? 0) - 1, lead?.lastElementChild?.children.length ?? 0];
  });
  const headers = ['First', 'Second'].filter(label => container.textContent?.includes(label));
  unmount();
  return { rows, headers };
};

describe('PushButtonSelector while it loads', () => {
  it('draws every known row with the parts that row has, under its own section', () => {
    expect(rowsOf(true)).toEqual(rowsOf(false));
    expect(rowsOf(true).rows).toEqual([
      [0, 1],
      [0, 2],
      [1, 1],
      [0, 1],
    ]);
  });

  it('draws no icon for rows not read yet when the host says they have none', () => {
    const icons = (optionIcons?: boolean) => {
      const { container, unmount } = render(
        <PushButtonSelector
          isLoading
          optionIcons={optionIcons}
          options={[]}
          selectedIds={[]}
          onSelectionChange={() => {}}
        />,
      );
      const count = [...container.querySelectorAll('[data-loading-item] .gap-3')].map(lead => lead.children.length - 1);
      unmount();
      return count;
    };
    expect(icons()).toEqual([1, 1, 1]);
    expect(icons(false)).toEqual([0, 0, 0]);
  });
});
