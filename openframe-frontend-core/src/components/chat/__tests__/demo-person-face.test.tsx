import { render, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { DemoPersonFace } from '../demo-person-face';

vi.mock('../../agent-identity', () => ({ useAgentAccents: () => () => 'cyan' }));
vi.mock('../../ui/square-avatar', () => ({
  SquareAvatar: ({ variant, className, loading }: { variant: string; className?: string; loading?: boolean }) => (
    <span data-testid="face" data-variant={variant} data-loading={loading} className={className} />
  ),
}));

const face = (props: Partial<Parameters<typeof DemoPersonFace>[0]>) => {
  const { container } = render(<DemoPersonFace agent="mingo" sizePx={24} {...props} />);
  return within(container).getByTestId('face');
};
const user = { name: 'Maya' };
const staff = { name: 'Dana', staff: true };

describe('DemoPersonFace', () => {
  it('draws a person who uses a computer round, and one who looks after them square with a ring', () => {
    expect(face({ person: user }).dataset.variant).toBe('round');
    expect(face({ person: user }).className).not.toContain('ring-2');
    expect(face({ person: staff }).dataset.variant).toBe('square');
    expect(face({ person: staff }).className).toContain('ring-2');
  });

  it('leaves the ring to a host that draws its own, and keeps the shape', () => {
    const drawn = face({ person: staff, framed: false });
    expect(drawn.dataset.variant).toBe('square');
    expect(drawn.className).not.toContain('ring-2');
  });

  it('is its loading form while nobody is known', () => {
    expect(face({}).dataset.loading).toBe('true');
  });
});
