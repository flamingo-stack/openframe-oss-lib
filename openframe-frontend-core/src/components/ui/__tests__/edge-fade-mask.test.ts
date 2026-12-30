import { describe, expect, it } from 'vitest';
import { edgeFadeMask } from '../edge-fade-mask';

describe('edgeFadeMask', () => {
  it('draws nothing when no edge fades', () => {
    expect(edgeFadeMask({})).toBeUndefined();
    expect(edgeFadeMask({ top: false, bottom: null })).toBeUndefined();
  });

  it('fades one edge to transparent, with no colour of its own', () => {
    expect(edgeFadeMask({ bottom: 48 })?.maskImage).toBe(
      'linear-gradient(to bottom, black calc(100% - 48px), transparent 100%)',
    );
    expect(edgeFadeMask({ top: '25%' })?.maskImage).toBe(
      'linear-gradient(to bottom, transparent 0, black 25%, black 100%)',
    );
  });

  it('fades both edges of an axis', () => {
    expect(edgeFadeMask({ left: 40, right: 40 })?.maskImage).toBe(
      'linear-gradient(to right, transparent 0, black 40px, black calc(100% - 40px), transparent 100%)',
    );
  });

  it('intersects the two axes', () => {
    const style = edgeFadeMask({ top: 40, left: 112 });
    expect(style?.maskImage).toBe(
      'linear-gradient(to bottom, transparent 0, black 40px, black 100%), linear-gradient(to right, transparent 0, black 112px, black 100%)',
    );
    expect(style?.maskComposite).toBe('intersect');
    expect(style?.WebkitMaskComposite).toBe('source-in');
  });
});
