/** The story page's cost tiles: however many a story has, they fill their rows. */
import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import type { FixDisruption } from '../../../../types/fix-disruption';
import type { SecurityStoryFigure, SecurityStoryImpact } from '../../../../types/security-story';
import { SECURITY_STORY_IMPACT_LABELS } from '../../../../utils/security-story-copy';
import { LoadingScope } from '../../../ui/loading-scope';
import { StoryImpact } from '../security-story-impact';

const figure = (value: string): SecurityStoryFigure => ({
  value,
  label: 'what it counts',
  study: { name: 'A study', url: 'https://study.test' },
});
const NONE: SecurityStoryImpact = { money: null, time: null, data: null, law: null, note: null, revenueBands: [] };
const DISRUPTION: FixDisruption = {
  level: 'medium',
  restart: 'app',
  downtime: 'Minutes.',
  mayStopWorking: 'Nothing known.',
  undo: 'yes',
  bestTime: 'Now',
  refs: [],
};

const CAPTIONS = [...Object.values(SECURITY_STORY_IMPACT_LABELS), 'Cost of fixing it'];

/** The columns class of the tiles' grid (none on one tile), and how many tiles it holds. */
function drawn(html: string): { columns: string | undefined; tiles: number } {
  return {
    columns: /content-md:grid-cols-\d/.exec(html)?.[0],
    tiles: CAPTIONS.filter(caption => screen.queryByText(caption)).length,
  };
}

describe('StoryImpact', () => {
  it('gives two tiles half the row each', () => {
    const { container } = render(
      <StoryImpact impact={{ ...NONE, money: figure('$186,000') }} disruption={DISRUPTION} />,
    );
    expect(drawn(container.innerHTML)).toEqual({ columns: 'content-md:grid-cols-2', tiles: 2 });
  });

  it('puts three tiles in one row', () => {
    const impact = { ...NONE, money: figure('$186,000'), time: figure('241 days') };
    const { container } = render(<StoryImpact impact={impact} disruption={DISRUPTION} />);
    expect(drawn(container.innerHTML)).toEqual({ columns: 'content-md:grid-cols-3', tiles: 3 });
  });

  it('puts four in two rows of two', () => {
    const impact = { ...NONE, money: figure('$186,000'), time: figure('241 days'), law: figure('72 hours') };
    const { container } = render(<StoryImpact impact={impact} disruption={DISRUPTION} />);
    expect(drawn(container.innerHTML)).toEqual({ columns: 'content-md:grid-cols-2', tiles: 4 });
  });

  it('gives one tile the whole row', () => {
    const { container } = render(<StoryImpact impact={{ ...NONE, money: figure('$186,000') }} />);
    expect(drawn(container.innerHTML)).toEqual({ columns: undefined, tiles: 1 });
  });

  it('loads as the three tiles most stories have', () => {
    const { container } = render(
      <LoadingScope loading>
        <StoryImpact impact={NONE} />
      </LoadingScope>,
    );
    expect(drawn(container.innerHTML)).toEqual({ columns: 'content-md:grid-cols-3', tiles: 3 });
  });
});
