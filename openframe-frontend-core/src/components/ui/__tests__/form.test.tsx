import { fireEvent, render, screen } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import { Form } from '../form';

it("is a form HubSpot's script never reads, with the host's own props", () => {
  const onSubmit = vi.fn((event: React.FormEvent) => event.preventDefault());
  render(
    <Form aria-label="Search" noValidate className="flex" onSubmit={onSubmit}>
      <button type="submit">Go</button>
    </Form>,
  );
  const form = screen.getByRole('form', { name: 'Search' });
  expect(form).toHaveAttribute('data-hs-do-not-collect', 'true');
  expect(form).toHaveAttribute('novalidate');
  expect(form).toHaveClass('flex');
  fireEvent.click(screen.getByRole('button', { name: 'Go' }));
  expect(onSubmit).toHaveBeenCalledTimes(1);
});
