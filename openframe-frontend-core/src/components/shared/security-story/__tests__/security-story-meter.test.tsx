import { render } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { SecurityStoryFigureTile } from '../security-story-figure-tile';
import { SecurityStoryImpactTile } from '../security-story-impact-tile';

const METER = { cells: 10, filled: 9, label: '9.3 of 10, critical', caption: '' };
const html = (ui: React.ReactElement) => render(ui).container.innerHTML;
/** The boxes that draw the line, and whether each is seen. */
const lines = (markup: string) =>
  [...markup.matchAll(/class="([^"]*border-t[^"]*)"/g)].map(([, classes]) => !classes.includes('invisible'));

describe('the line over a meter', () => {
  it('is drawn over every meter, with a title or without one, once', () => {
    expect(lines(html(<SecurityStoryImpactTile caption="Severity" headline="9.3 of 10" meter={METER} />))).toEqual([
      true,
    ]);
    expect(
      lines(html(<SecurityStoryImpactTile caption="Chance" headline="9%" meter={METER} meterTitle="Compared" />)),
    ).toEqual([true]);
    const figure = { value: '40%', label: 'of companies', source: 'A study', url: 'https://example.com' };
    expect(lines(html(<SecurityStoryFigureTile figure={figure as never} size="lead" />))).toEqual([true]);
  });

  it('is not seen on a tile with no meter, and is part of the loading form', () => {
    expect(lines(html(<SecurityStoryImpactTile caption="Used in attacks" headline="Not known" />))).toEqual([false]);
    expect(lines(html(<SecurityStoryImpactTile caption="Severity" loading />))).toEqual([true]);
  });
});
