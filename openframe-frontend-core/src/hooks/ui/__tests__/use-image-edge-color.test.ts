import { describe, expect, it } from 'vitest';
import { groundColorOf } from '../use-image-edge-color';

/** An RGBA buffer of `w`×`h` from a pixel function. */
function picture(w: number, h: number, px: (x: number, y: number) => [number, number, number, number?]) {
  const data = new Uint8ClampedArray(w * h * 4);
  for (let y = 0; y < h; y++)
    for (let x = 0; x < w; x++) {
      const [r, g, b, a = 255] = px(x, y);
      data.set([r, g, b, a], (y * w + x) * 4);
    }
  return data;
}

describe('groundColorOf', () => {
  it('reads the outer ring, not the vignette inside it', () => {
    const w = 256;
    const h = 144;
    // A ground of 46 at the rim, lightening to 90 at the centre (the covers' vignette, exaggerated).
    const shade = (x: number, y: number) =>
      Math.round(90 - 44 * Math.min(1, Math.hypot((x - w / 2) / (w / 2), (y - h / 2) / (h / 2)) / Math.SQRT2));
    const data = picture(w, h, (x, y) => [shade(x, y), shade(x, y), shade(x, y) + 4]);
    // The outermost pixel row's own median: the colour a contained picture meets its box at.
    const rim = [
      ...Array.from({ length: w }, (_, x) => shade(x, 0)),
      ...Array.from({ length: h }, (_, y) => shade(0, y)),
    ].sort((a, b) => a - b);
    const [r] = (groundColorOf(data, w, h)?.match(/\d+/g) ?? []).map(Number);
    expect(Math.abs(r - rim[Math.floor(rim.length / 2)])).toBeLessThanOrEqual(2);
  });

  it('keeps the ground when art reaches part of the edge', () => {
    const data = picture(200, 100, (x, y) => (x < 60 && y > 30 ? [250, 210, 40] : [30, 40, 80]));
    expect(groundColorOf(data, 200, 100)).toBe('rgb(30, 40, 80)');
  });

  it('is not split by a bucket boundary', () => {
    // Grain around 64, the boundary of two 16-step buckets.
    const data = picture(120, 80, (x, y) => {
      const v = 60 + ((x * 7 + y * 13) % 9);
      return [v, v, v];
    });
    expect(groundColorOf(data, 120, 80)).toBe('rgb(64, 64, 64)');
  });

  it('has no ground when the border is transparent (a logo on padding)', () => {
    const data = picture(100, 80, (x, y) => (x > 10 && x < 90 && y > 8 && y < 72 ? [220, 30, 40] : [0, 0, 0, 0]));
    expect(groundColorOf(data, 100, 80)).toBeNull();
  });
});
