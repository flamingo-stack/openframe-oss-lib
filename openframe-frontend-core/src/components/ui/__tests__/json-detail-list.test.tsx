/** What `JsonDetailList` draws for each kind of value: an object, a JSON string, prose that is not JSON, and a list. */

import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { JsonDetailList } from '../json-detail-list';

describe('JsonDetailList', () => {
  it.each([
    ['an object', { rule_id: 'no-hex' }],
    ['the same object as a JSON string', '{"rule_id":"no-hex"}'],
  ])('lists the fields of %s', (_name, data) => {
    render(<JsonDetailList data={data} />);
    expect(screen.getByText('Rule id')).toBeInTheDocument();
    expect(screen.getByText('no-hex')).toBeInTheDocument();
  });

  it('shows a string that is not JSON as it was written', () => {
    render(<JsonDetailList data="retried 3 times, gave up" />);
    expect(screen.getByText('retried 3 times, gave up')).toBeInTheDocument();
  });

  it('draws a JSON list as its values, never as the JSON text', () => {
    render(<JsonDetailList data='["first.tsx","second.tsx"]' />);
    expect(screen.getByText(/first\.tsx/)).toBeInTheDocument();
    expect(screen.queryByText(/\["first/)).not.toBeInTheDocument();
  });
});
