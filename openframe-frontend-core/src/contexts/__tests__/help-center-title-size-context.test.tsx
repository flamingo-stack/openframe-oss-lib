import { renderHook } from '@testing-library/react';
import type { ReactNode } from 'react';
import { describe, expect, it } from 'vitest';
import { HelpCenterTitleSizeProvider, useHelpCenterTitleSize } from '../help-center-title-size-context';

describe('useHelpCenterTitleSize', () => {
  it("is 'h1', the hub's unified Help Center header, where the host mounts no provider", () => {
    const { result } = renderHook(() => useHelpCenterTitleSize());
    expect(result.current).toBe('h1');
  });

  it('reads the size the host states once at the root', () => {
    const wrapper = ({ children }: { children: ReactNode }) => (
      <HelpCenterTitleSizeProvider size="h2">{children}</HelpCenterTitleSizeProvider>
    );
    const { result } = renderHook(() => useHelpCenterTitleSize(), { wrapper });
    expect(result.current).toBe('h2');
  });

  it('is exported from the contexts barrel', async () => {
    const barrel = await import('../index');
    expect(barrel.HelpCenterTitleSizeProvider).toBe(HelpCenterTitleSizeProvider);
    expect(barrel.useHelpCenterTitleSize).toBe(useHelpCenterTitleSize);
  });
});
