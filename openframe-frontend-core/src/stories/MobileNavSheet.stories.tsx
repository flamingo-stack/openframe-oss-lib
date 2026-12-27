import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import { fn } from 'storybook/test';
import { Logout02Icon, UserIcon } from '../components/icons-v2-generated';
import { OpenframeLogoIcon } from '../components/icons-v2-generated/logos/openframe-logo-icon';
import { MobileNavSheet } from '../components/navigation/mobile-nav-sheet';
import { SocialIconRow, siteNavSocialLinks } from '../components/social-icon-row';
import { Button } from '../components/ui/button';
import { simpleNav, siteNav } from './site-nav-fixtures';

const logo = (
  <OpenframeLogoIcon
    secondaryColor="var(--color-accent-primary)"
    className="h-6 w-6 shrink-0"
    color="var(--color-text-primary)"
  />
);

const meta = {
  title: 'Navigation/MobileNavSheet',
  component: MobileNavSheet,
  parameters: {
    layout: 'fullscreen',
    viewport: { defaultViewport: 'mobile1' },
    docs: {
      description: {
        component:
          'The site navigation below `lg`: a full-screen sheet from the same `SiteNav` as the header, every link in view ' +
          'in named groups. The CTA and Sign in follow a short list and stay at the bottom of the screen over a long one.',
      },
    },
  },
  args: { isOpen: true, onClose: fn(), logo },
} satisfies Meta<typeof MobileNavSheet>;

export default meta;
type Story = StoryObj<typeof meta>;

/** The marketing site: the ask field, a long list, the CTA and Sign in in view. */
export const Site: Story = {
  args: { nav: siteNav, askAI: { source: 'flamingo', label: 'Ask Mingo anything…' } },
};

/** A simple platform with live counters and the host's CTA node: the button follows the short list. */
export const SimplePlatform: Story = {
  args: {
    nav: simpleNav,
    badges: { messages: 3, requests: 12 },
    social: <SocialIconRow compact links={siteNavSocialLinks(siteNav.brand.social)} />,
    cta: <Button onClick={fn()}>Join the waitlist</Button>,
  },
};

/** Signed in: the Account group is last, where the button was. */
export const SignedIn: Story = {
  args: {
    nav: { ...simpleNav, primaryCta: 'none' },
    account: {
      name: 'Ada Lovelace',
      email: 'ada@example.com',
      items: [
        { id: 'profile', label: 'Profile', href: '/profile', icon: <UserIcon /> },
        { id: 'sign-out', label: 'Sign out', onSelect: fn(), icon: <Logout02Icon /> },
      ],
    },
  },
};

/** Signed in, while who it is is still being read: the person's row is its skeleton, the places are ready. */
export const SignedInLoading: Story = {
  args: {
    ...SignedIn.args,
    account: { loading: true, items: SignedIn.args?.account?.items ?? [] },
  },
};
