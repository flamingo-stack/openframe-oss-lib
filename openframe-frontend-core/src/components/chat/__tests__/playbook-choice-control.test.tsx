import { fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';

import type { ChatPlaybookField, ChatPlaybookOption } from '../../../chat-protocol/playbook';
import { PlaybookChoiceControl } from '../playbook-choice-control';

const FIELD: ChatPlaybookField = {
  name: 'when',
  question: 'When?',
  kind: 'choice',
  required: true,
  options: [
    { value: 'Now', label: 'Now' },
    { value: 'Tonight', label: 'Tonight' },
  ],
};

function open(field: ChatPlaybookField) {
  const onChange = vi.fn();
  function Host() {
    const [value, setValue] = useState<readonly ChatPlaybookOption[]>([]);
    const change = (next: readonly ChatPlaybookOption[]) => {
      onChange(next.map(option => option.value));
      setValue(next);
    };
    return <PlaybookChoiceControl command="patch" field={field} value={value} disabled={false} onChange={change} />;
  }
  render(<Host />);
  return onChange;
}
const own = () => screen.getByLabelText('When? Your own answer');
const type = (text: string) => fireEvent.change(own(), { target: { value: text } });

describe('a playbook question with choices', () => {
  it('takes own words, also ones that start as a listed answer', () => {
    const onChange = open(FIELD);
    type('Now');
    expect(own()).toHaveValue('Now');
    type('Now and then');
    expect(onChange).toHaveBeenLastCalledWith(['Now and then']);
  });

  it('one answer: a pick replaces own words, and own words replace a pick', () => {
    const onChange = open(FIELD);
    type('Sunday');
    fireEvent.click(screen.getByText('Tonight'));
    expect(onChange).toHaveBeenLastCalledWith(['Tonight']);
    expect(own()).toHaveValue('');
    type('Sunday');
    expect(onChange).toHaveBeenLastCalledWith(['Sunday']);
  });

  it('several answers: own words go beside the picks', () => {
    const onChange = open({ ...FIELD, many: true });
    fireEvent.click(screen.getByText('Now'));
    type('Sunday');
    expect(onChange).toHaveBeenLastCalledWith(['Now', 'Sunday']);
  });

  it('has no field for own words where only the listed answers are taken', () => {
    open({ ...FIELD, listedOnly: true });
    expect(screen.queryByLabelText('When? Your own answer')).toBeNull();
  });
});
