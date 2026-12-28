import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import { P } from '../typography';

/** Each bar is this share of its line's height. */
const barsIn = (html: string) => html.split('h-[0.7lh]').length - 1;

describe('P', () => {
  it('draws as many bars as the text usually takes, and never the text, while it is read', () => {
    const loading = renderToStaticMarkup(
      <P loading lines={3}>
        Words
      </P>,
    );
    expect(barsIn(loading)).toBe(3);
    expect(loading).not.toContain('Words');
    // A `div` inside a paragraph is invalid HTML.
    expect(loading).not.toContain('<div');
    const loaded = renderToStaticMarkup(<P lines={3}>Words</P>);
    expect(barsIn(loaded)).toBe(0);
    expect(loaded).toContain('Words');
  });

  it('takes its lines per width, and stays the heading it is', () => {
    const html = renderToStaticMarkup(<P as="h1" size="h1" loading lines={{ phone: 4, md: 2, lg: 1 }} />);
    expect(html).toMatch(/^<h1 /);
    expect(barsIn(html)).toBe(4 + 2 + 1);
  });
});
