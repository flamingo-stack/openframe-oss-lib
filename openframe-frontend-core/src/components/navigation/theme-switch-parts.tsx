import { MoonIcon } from '../icons-v2-generated/weather-and-nature/moon-icon';
import { Sun01Icon } from '../icons-v2-generated/weather-and-nature/sun-01-icon';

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

export function ThemeSwitchName() {
  return (
    <>
      <span className={IN_DARK}>Switch to light mode</span>
      <span className={IN_LIGHT}>Switch to dark mode</span>
    </>
  );
}
