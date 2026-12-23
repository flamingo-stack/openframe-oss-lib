import type { ReactElement } from 'react';
import { renderToString } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import { LoadingScope } from '../loading-scope';
import { ProgressBar } from '../progress-bar';

/** The bar's box in first-paint markup (no segment is counted yet): its height classes and the values they read. */
function box(bar: ReactElement) {
  const tag = renderToString(bar).match(/<div[^>]*--progress-bar-height:[^>]*>/)?.[0] ?? '';
  return {
    heightClasses: tag.match(/(?<=[\s"])(?:content-md:)?h-[^\s"]+/g),
    mobile: tag.match(/--progress-bar-height-mobile:(\w+)/)?.[1],
    desktop: tag.match(/--progress-bar-height:(\w+)/)?.[1],
  };
}

const HEIGHT_CLASSES = ['h-[var(--progress-bar-height-mobile)]', 'content-md:h-[var(--progress-bar-height)]'];

describe('ProgressBar height', () => {
  it.each([
    ['the default', {}, '8px', '24px'],
    ["the host's own", { height: 6, mobileHeight: 4 }, '4px', '6px'],
  ])('takes %s height while it loads and before its segments are counted', (_, props, mobile, desktop) => {
    const expected = { heightClasses: HEIGHT_CLASSES, mobile, desktop };

    expect(box(<ProgressBar progress={0} loading {...props} />)).toEqual(expected);
    expect(box(<ProgressBar progress={0} {...props} />)).toEqual(expected);
  });

  it("keeps the host's own height in a loading scope", () => {
    const inScope = (
      <LoadingScope>
        <ProgressBar progress={0} height={6} mobileHeight={6} />
      </LoadingScope>
    );
    expect(box(inScope)).toEqual({ heightClasses: HEIGHT_CLASSES, mobile: '6px', desktop: '6px' });
  });
});
