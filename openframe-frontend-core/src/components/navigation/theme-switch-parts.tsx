import { MoonIcon } from '../icons-v2-generated/weather-and-nature/moon-icon';
import { Sun01Icon } from '../icons-v2-generated/weather-and-nature/sun-01-icon';
import type { Theme } from '../providers/theme-provider';

/**
 * Both themes' parts are in the markup and CSS shows the one for the page's theme: `data-theme` is on `<html>` before
 * the first paint, while React learns the visitor's choice only after hydration, so a glyph or a name picked in JS
 * would be the wrong one until then.
 */
const IN_DARK = '[[data-theme=light]_&]:hidden';
const IN_LIGHT = 'hidden [[data-theme=light]_&]:inline';

export function ThemeSwitchGlyph() {
  return (
    <>
      <Sun01Icon aria-hidden="true" className={IN_DARK} />
      <MoonIcon aria-hidden="true" className={IN_LIGHT} />
    </>
  );
}

/** What the switch does, by the theme the page is in. */
export const THEME_SWITCH_NAME: Record<Theme, string> = {
  dark: 'Switch to light mode',
  light: 'Switch to dark mode',
};

export function ThemeSwitchName() {
  return (
    <>
      <span className={IN_DARK}>{THEME_SWITCH_NAME.dark}</span>
      <span className={IN_LIGHT}>{THEME_SWITCH_NAME.light}</span>
    </>
  );
}
