import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { Input } from '../components/ui/input';
import { Select, SelectTrigger, SelectValue } from '../components/ui/select';

/** A table cell's select and field fit their row: 32px, the smaller type, no fill or border until hovered. */
describe('density="cell"', () => {
  it('draws a 32px borderless select trigger with the small type, and the form trigger keeps 48px', () => {
    const { rerender } = render(
      <Select value="a">
        <SelectTrigger density="cell" aria-label="Model">
          <SelectValue />
        </SelectTrigger>
      </Select>,
    );
    const cell = screen.getByRole('combobox', { name: 'Model' }).className;
    expect(cell).toContain('h-8');
    expect(cell).toContain('text-h6');
    expect(cell).toContain('border-transparent');
    expect(cell).not.toContain('md:h-12');

    rerender(
      <Select value="a">
        <SelectTrigger aria-label="Model">
          <SelectValue />
        </SelectTrigger>
      </Select>,
    );
    const field = screen.getByRole('combobox', { name: 'Model' }).className;
    expect(field).toContain('md:h-12');
    expect(field).toContain('text-h4');
  });

  it('draws an input in the small type', () => {
    render(<Input density="cell" aria-label="Claims" defaultValue="2" />);
    expect(screen.getByRole('textbox', { name: 'Claims' }).className).toContain('text-h6');
  });
});
