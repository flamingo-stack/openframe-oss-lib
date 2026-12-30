import { render, screen } from '@testing-library/react';
import type { ReactNode } from 'react';
import { expect, it } from 'vitest';
import { registerLink } from '../../../embed-shims/next-link';
import { EntityTagBadges } from '../entity-tag-badges';

const TAGS = [{ tag_id: 1, name: 'Firewall', slug: 'firewall' }];
const link = () => screen.getByRole('link', { name: /firewall/i });

it("opens a tag's list through the host's own link, and as a plain one in a host that has none", () => {
  const { unmount } = render(<EntityTagBadges tags={TAGS} basePath="/stories" />);
  expect(link()).toHaveAttribute('href', '/stories?tags=firewall');
  expect(link()).not.toHaveAttribute('data-host');
  unmount();

  registerLink(({ href, children }: { href: string; children: ReactNode }) => (
    <a href={href} data-host="">
      {children}
    </a>
  ));
  render(<EntityTagBadges tags={TAGS} basePath="/stories" />);
  expect(link()).toHaveAttribute('href', '/stories?tags=firewall');
  expect(link()).toHaveAttribute('data-host');
});
