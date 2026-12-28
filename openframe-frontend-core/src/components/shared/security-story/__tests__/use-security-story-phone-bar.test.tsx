/**
 * The phone bar of a story page: it comes once the meta row is under the site header, at the height the header has.
 */
import { renderHook } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { ContentAreaWidthContext } from '../../../../hooks/ui/use-content-breakpoint';
import { useSecurityStoryPhoneBar } from '../use-security-story-phone-bar';

function boxAt(rect: Partial<DOMRect>): { current: HTMLDivElement } {
  const element = document.createElement('div');
  vi.spyOn(element, 'getBoundingClientRect').mockReturnValue(rect as DOMRect);
  return { current: element };
}

let siteHeader: HTMLElement | undefined;

/** Whether the bar shows with a header this tall and the meta row's bottom edge there. */
function barShows({ header, metaBottom, width = 390 }: { header: number; metaBottom: number; width?: number }) {
  siteHeader = document.createElement('header');
  siteHeader.setAttribute('data-site-header', '');
  Object.defineProperty(siteHeader, 'offsetHeight', { value: header });
  document.body.append(siteHeader);
  const metaRef = boxAt({ bottom: metaBottom });
  const railRef = boxAt({ top: 5000 });
  const { result } = renderHook(() => useSecurityStoryPhoneBar({ metaRef, railRef }), {
    wrapper: ({ children }) => (
      <ContentAreaWidthContext.Provider value={width}>{children}</ContentAreaWidthContext.Provider>
    ),
  });
  return result.current;
}

afterEach(() => {
  siteHeader?.remove();
});

describe('useSecurityStoryPhoneBar', () => {
  it('waits while the meta row still shows below a 64px header', () => {
    expect(barShows({ header: 64, metaBottom: 68 })).toBe(false);
  });

  it('shows once the meta row is under the header', () => {
    expect(barShows({ header: 64, metaBottom: 60 })).toBe(true);
  });

  it('never shows on a wide content area', () => {
    expect(barShows({ header: 72, metaBottom: 60, width: 1200 })).toBe(false);
  });
});
