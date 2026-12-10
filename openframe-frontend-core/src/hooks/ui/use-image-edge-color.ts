'use client';

import { useState, useEffect } from 'react';
import { useLoadingScope } from '../../components/ui/loading-scope';
import { resizedImageUrl } from '../../embed-shims/next-image';
import { IMAGE_FIXED_WIDTHS } from '../../styles/image-sizes';

/**
 * The sample is drawn this wide at most, so that is all of the picture that is downloaded: a width of the image-size
 * table's fixed ladder (256), enough that the outer ring is a few true pixels of the picture's border rather than a
 * blur of border and content.
 */
const EDGE_SAMPLE_WIDTH = IMAGE_FIXED_WIDTHS[3];

/** How deep the border ring is, as a share of the sample's short side (at least one pixel). */
const RING_DEPTH_SHARE = 0.02;
/** A ring less opaque than this share is transparent padding: the picture has no ground of its own. */
const MIN_OPAQUE_SHARE = 0.5;
/** The coarse step pixels are grouped by to find the border's commonest colour. */
const BUCKET_STEP = 16;
/** A ring pixel this close (per channel) to the commonest colour is part of the ground. */
const GROUND_TOLERANCE = 24;

const median = (values: number[]): number => {
  const sorted = [...values].sort((a, b) => a - b);
  return sorted[Math.floor(sorted.length / 2)];
};

/**
 * The colour of a picture's GROUND: its outermost ring of pixels (the border band a contained picture meets its box
 * at), never the band inside it. The ring's commonest colour (16-step buckets) picks the ground when the border is
 * mixed (sky and sand); the answer is the per-channel MEDIAN of every ring pixel within 24 levels of it, so a bucket
 * boundary, a vignette, a few pixels of art reaching the edge or a compression speck never moves it. `null` when the
 * ring is mostly transparent: a logo on transparent padding has no ground, and its box keeps the caller's own.
 *
 * Pure (an RGBA buffer in, a colour out), so it is tested without a canvas. Measured on eight story covers: the
 * full-resolution ring's median within one level on every channel.
 */
export function groundColorOf(data: ArrayLike<number>, w: number, h: number): string | null {
  const depth = Math.max(1, Math.round(Math.min(w, h) * RING_DEPTH_SHARE));
  const ring: Array<[number, number, number]> = [];
  let total = 0;
  for (let y = 0; y < h; y++) {
    const edgeRow = y < depth || y >= h - depth;
    for (let x = 0; x < w; x++) {
      if (!edgeRow && x >= depth && x < w - depth) continue;
      total++;
      const i = (y * w + x) * 4;
      if (data[i + 3] < 128) continue;
      ring.push([data[i], data[i + 1], data[i + 2]]);
    }
  }
  if (total === 0 || ring.length < total * MIN_OPAQUE_SHARE) return null;

  const buckets = new Map<string, { sum: [number, number, number]; count: number }>();
  for (const [r, g, b] of ring) {
    const key = `${Math.floor(r / BUCKET_STEP)},${Math.floor(g / BUCKET_STEP)},${Math.floor(b / BUCKET_STEP)}`;
    const bucket = buckets.get(key) ?? { sum: [0, 0, 0] as [number, number, number], count: 0 };
    bucket.sum[0] += r;
    bucket.sum[1] += g;
    bucket.sum[2] += b;
    bucket.count++;
    buckets.set(key, bucket);
  }
  let top = { sum: [0, 0, 0] as [number, number, number], count: 0 };
  for (const bucket of buckets.values()) if (bucket.count > top.count) top = bucket;
  const centre = top.sum.map(v => v / top.count);
  const ground = ring.filter(px => px.every((v, c) => Math.abs(v - centre[c]) <= GROUND_TOLERANCE));
  const [r, g, b] = [0, 1, 2].map(c => median(ground.map(px => px[c])));
  return `rgb(${r}, ${g}, ${b})`;
}

/** Draw the picture at the sample's size and read its ground (`groundColorOf`). */
function extractEdgeColor(img: HTMLImageElement): string | null {
  const canvas = document.createElement('canvas');
  const ctx = canvas.getContext('2d', { willReadFrequently: true });
  if (!ctx) return null;
  const scale = Math.min(1, EDGE_SAMPLE_WIDTH / img.naturalWidth, EDGE_SAMPLE_WIDTH / img.naturalHeight);
  const w = Math.max(1, Math.round(img.naturalWidth * scale));
  const h = Math.max(1, Math.round(img.naturalHeight * scale));
  canvas.width = w;
  canvas.height = h;
  ctx.drawImage(img, 0, 0, w, h);
  return groundColorOf(ctx.getImageData(0, 0, w, h).data, w, h);
}

/**
 * Hook that reads a picture's ground (`groundColorOf`: its outer border ring) from its URL.
 * Returns a CSS color string for use as a background behind object-contain images, or the
 * fallback when the picture has none (a transparent border) or cannot be read.
 *
 * Always sets crossOrigin='anonymous' — required for canvas pixel access.
 * Most CDNs (Supabase, Cloudflare, our image proxy) return CORS headers.
 * If the server doesn't support CORS, onerror fires and we use the fallback.
 *
 * @param imageUrl - URL of the image to analyze
 * @param fallback - Fallback color if extraction fails (default: '#000000')
 * @returns CSS color string (e.g., 'rgb(57, 57, 61)')
 */
export function useImageEdgeColor(givenUrl: string | undefined | null, fallback = '#000000'): string {
  // In a loading scope the picture is not drawn, so its colour is not sampled.
  const imageUrl = useLoadingScope() ? null : givenUrl;
  const [color, setColor] = useState(fallback);

  // Losing the url (or being given a different fallback) is a prop-driven
  // reset, so it happens while rendering — React's documented alternative to a
  // sync-from-props effect. From the effect it would commit one frame with the
  // departed image's colour still painted behind an image that is already gone.
  const [resetFor, setResetFor] = useState({ imageUrl, fallback });
  if (resetFor.imageUrl !== imageUrl || resetFor.fallback !== fallback) {
    setResetFor({ imageUrl, fallback });
    if (!imageUrl) setColor(fallback);
  }

  useEffect(() => {
    if (!imageUrl) return undefined;

    let cancelled = false;
    const img = new Image();
    img.crossOrigin = 'anonymous';

    img.onload = () => {
      if (cancelled) return;
      try {
        setColor(extractEdgeColor(img) ?? fallback);
      } catch {
        setColor(fallback);
      }
    };

    // The picture is asked for at the sample's size (a card's cover is often a
    // multi-hundred-KB original, and this is a second request for it). When the
    // host cannot serve that size, the original is tried once.
    const sampleUrl = resizedImageUrl(imageUrl, EDGE_SAMPLE_WIDTH);
    let triedOriginal = sampleUrl === imageUrl;
    img.onerror = () => {
      if (cancelled) return;
      if (!triedOriginal) {
        triedOriginal = true;
        img.src = imageUrl;
        return;
      }
      setColor(fallback);
    };

    img.src = sampleUrl;

    return () => {
      cancelled = true;
    };
  }, [imageUrl, fallback]);

  return color;
}
