/** The light/dark switch (`ThemeToggleButton`): the choice reaches `<html>` and is kept. */

import { fireEvent, render, screen } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { SiteNav } from '../../../types/navigation';
import { THEME_STORAGE_KEY, ThemeProvider } from '../../providers/theme-provider';
import { MobileNavSheet } from '../mobile-nav-sheet';
import { SiteHeader } from '../site-header';
import { ThemeToggleButton } from '../theme-toggle-button';

const theme = () => document.documentElement.getAttribute('data-theme');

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

describe('where it is drawn', () => {
  const nav = { brand: { name: 'OpenMSP' }, menus: [], footerColumns: [], primaryCta: 'none' } as unknown as SiteNav;
  it('is drawn by the header as its preferences', () => {
    render(<SiteHeader nav={nav} pathname="/" logo="Logo" preferences={<ThemeToggleButton />} />, {
      wrapper: ThemeProvider,
    });
    expect(screen.getByRole('button', { name: 'Switch to light mode' })).toBeInTheDocument();
  });

  it('is a named row of the mobile menu', () => {
    render(
      <MobileNavSheet
        nav={nav}
        isOpen
        onClose={() => {}}
        pathname="/"
        logo="Logo"
        preferences={<ThemeToggleButton variant="row" />}
      />,
      { wrapper: ThemeProvider },
    );
    fireEvent.click(screen.getByText('Switch to light mode'));
    expect(theme()).toBe('light');
    expect(screen.getByText('Switch to dark mode')).toBeInTheDocument();
  });
});
