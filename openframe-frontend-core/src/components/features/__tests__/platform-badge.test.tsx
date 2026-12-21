import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { PlatformBadge } from '../platform-badge';

const platform = { id: 'agent-fae', name: 'openframe', display_name: 'Fae' };

describe('PlatformBadge', () => {
  it('draws a mark it is given in the platform mark’s place, at the badge’s icon size', () => {
    render(<PlatformBadge platform={platform} mark={className => <span data-testid="mark" className={className} />} />);
    expect(screen.getByTestId('mark').className).toBe('h-4 w-4');
    expect(screen.getByText('Fae')).toBeTruthy();
  });

  it('sizes the mark with the badge', () => {
    render(
      <PlatformBadge
        platform={platform}
        size="md"
        mark={className => <span data-testid="mark" className={className} />}
      />,
    );
    expect(screen.getByTestId('mark').className).toBe('h-5 w-5');
  });
});
