/** The light/dark switch (`ThemeToggleButton`): the choice reaches `<html>` and is kept. */

import { fireEvent, render, screen } from '@testing-library/react';
import { renderToString } from 'react-dom/server';
import { afterAll, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { THEME_STORAGE_KEY, ThemeProvider } from '../../providers/theme-provider';
import { ThemeToggleButton } from '../theme-toggle-button';
import { ThemeToggleRow } from '../theme-toggle-row';

const theme = () => document.documentElement.getAttribute('data-theme');

// jsdom loads no stylesheet: what the parts' two class names (`theme-switch-parts.tsx`) do on the page.
const css = document.createElement('style');
css.textContent = `
  [class^='hidden '] { display: none }
  [data-theme=light] [class$=':hidden'] { display: none }
  [data-theme=light] [class$=':inline'] { display: inline }`;
beforeAll(() => document.head.append(css));
afterAll(() => css.remove());

beforeEach(() => {
  localStorage.clear();
  document.documentElement.removeAttribute('data-theme');
});

describe('ThemeToggleButton', () => {
  it('starts dark, switches to light and back, and remembers the choice', () => {
    render(<ThemeToggleButton />, { wrapper: ThemeProvider });
    expect(theme()).toBe('dark');

    fireEvent.click(screen.getByRole('button', { name: 'Switch to light mode' }));
    expect(theme()).toBe('light');
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('light');

    fireEvent.click(screen.getByRole('button', { name: 'Switch to dark mode' }));
    expect(theme()).toBe('dark');
    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('dark');
  });

  it('tells the app which theme the visitor picked, and nothing on load', () => {
    localStorage.setItem(THEME_STORAGE_KEY, 'light');
    const onThemeChange = vi.fn();
    render(<ThemeToggleButton onThemeChange={onThemeChange} />, { wrapper: ThemeProvider });
    expect(onThemeChange).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: 'Switch to dark mode' }));
    expect(onThemeChange).toHaveBeenCalledExactlyOnceWith('dark');
  });

  it('opens on the remembered theme', () => {
    localStorage.setItem(THEME_STORAGE_KEY, 'light');
    render(<ThemeToggleButton />, { wrapper: ThemeProvider });
    expect(theme()).toBe('light');
    expect(screen.getByRole('button', { name: 'Switch to dark mode' })).toBeInTheDocument();
  });
});

describe('before React knows the theme (the server render)', () => {
  it('already names the theme of the page, and a click leaves it', () => {
    const html = renderToString(
      <ThemeProvider>
        <ThemeToggleButton />
        <ThemeToggleRow />
      </ThemeProvider>,
    );
    document.documentElement.setAttribute('data-theme', 'light');
    render(<div dangerouslySetInnerHTML={{ __html: html }} />);
    expect(screen.getAllByRole('button', { name: 'Switch to dark mode' })).toHaveLength(2);
    expect(screen.queryByRole('button', { name: /light/ })).toBeNull();
  });

  it('switches away from the theme the page shows, whatever React holds', () => {
    const onThemeChange = vi.fn();
    render(<ThemeToggleButton onThemeChange={onThemeChange} />, { wrapper: ThemeProvider });
    document.documentElement.setAttribute('data-theme', 'light');
    fireEvent.click(screen.getByRole('button'));
    expect(onThemeChange).toHaveBeenCalledExactlyOnceWith('dark');
  });
});

describe('ThemeToggleRow', () => {
  it('shows its name and switches', () => {
    render(<ThemeToggleRow />, { wrapper: ThemeProvider });
    fireEvent.click(screen.getByRole('button', { name: 'Switch to light mode' }));
    expect(theme()).toBe('light');
    expect(screen.getByText('Switch to dark mode')).toBeVisible();
    expect(screen.getByText('Switch to light mode')).not.toBeVisible();
  });
});
