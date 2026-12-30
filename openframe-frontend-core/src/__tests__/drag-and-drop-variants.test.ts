/**
 * `can-drag:` / `no-drag:` (`odsDragAndDropPlugin` in tailwind.config.ts) show the reorder control of the device before
 * the app starts, so they must ask exactly what `useReorderControls` asks afterwards: a difference would hide the one
 * control the hook keeps.
 */
import postcss, { type AtRule } from 'postcss';
import tailwindcss from 'tailwindcss';
import { describe, expect, it } from 'vitest';
import config from '../../tailwind.config';
import { DRAG_AND_DROP_MEDIA_QUERY } from '../hooks/ui/use-drag-and-drop-enabled';

async function compile(classes: string) {
  const result = await postcss([
    tailwindcss({ ...config, content: [{ raw: `<div class="${classes}"></div>`, extension: 'html' }] }),
  ]).process('@tailwind utilities;', { from: undefined });
  return result.root;
}

describe('can-drag / no-drag variants', () => {
  it.each([
    ['can-drag', DRAG_AND_DROP_MEDIA_QUERY],
    ['no-drag', `not all and ${DRAG_AND_DROP_MEDIA_QUERY}`],
  ])('%s asks the query the hook asks', async (variant, query) => {
    const root = await compile(`${variant}:hidden`);
    const asked: string[] = [];
    root.walkRules(rule => {
      if (rule.selector !== `.${variant}\\:hidden`) return;
      asked.push((rule.parent as AtRule).params);
    });
    expect(asked).toEqual([query]);
  });

  it('stacks with a content-area step', async () => {
    const root = await compile('can-drag:content-md:flex-row');
    const css = root.toString();
    expect(css).toContain(`@media ${DRAG_AND_DROP_MEDIA_QUERY}`);
    expect(css).toContain('@container ods-content (min-width: 720px)');
  });
});
