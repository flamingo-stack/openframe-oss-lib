import { fireEvent, render, screen } from '@testing-library/react';
import { expect, it } from 'vitest';
import { CheckboxBlock } from '../checkbox-block';

it('is part of a plain form: a ticked box is submitted under its name, with nothing kept by the host', () => {
  render(
    <form data-testid="form">
      <CheckboxBlock id="always" name="always" label="Always do this" />
    </form>,
  );
  const submitted = () => Object.fromEntries(new FormData(screen.getByTestId<HTMLFormElement>('form')));
  expect(submitted()).toEqual({});
  fireEvent.click(screen.getByRole('checkbox', { name: 'Always do this' }));
  expect(submitted()).toEqual({ always: 'on' });
});
