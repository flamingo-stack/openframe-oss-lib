/**
 * A guide's page lists the guides beside it in its section, whether its host hands them over (the hub's page) or only
 * names the guide's endpoint (the OpenFrame app), whose answer carries them.
 */
import { render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { type ChatRuntime, ChatRuntimeContext } from '../../../contexts/chat-runtime-context';
import { ownRouteOf } from '../../../utils/own-routes';
import type { OnboardingGuide } from '../../chat/types/entities/onboarding-guide';
import { OnboardingGuideDetailView } from '../onboarding-guide-detail-view';

const guide = (slug: string, more: Partial<OnboardingGuide> = {}) =>
  ({
    id: slug,
    slug,
    title: `Guide ${slug}`,
    section: 'Phase 1',
    step_order: 1,
    section_order: 1,
    content: 'Text.',
    status: 'published',
    url: `https://hub.openframe.ai/onboarding-guides/${slug}`,
    ...more,
  }) as OnboardingGuide;

const runtime = {
  endpoints: { chatStreamUrl: '/chat' },
  navigation: {
    mode: 'host',
    ownPage: (href: string) =>
      ownRouteOf(href, { '/onboarding-guides/:slug': slug => `/help-center/onboarding-guides/detail?slug=${slug}` }),
  },
  source: 'openframe',
} as unknown as ChatRuntime;

const answer = (body: unknown) =>
  vi.stubGlobal(
    'fetch',
    vi.fn(() => Promise.resolve(Response.json(body))),
  );
const show = (props: Partial<Parameters<typeof OnboardingGuideDetailView>[0]>) =>
  render(
    <ChatRuntimeContext.Provider value={runtime}>
      <OnboardingGuideDetailView shell={false} {...props} />
    </ChatRuntimeContext.Provider>,
  );
const cardOf = (slug: string) => screen.getByRole('link', { name: new RegExp(`Guide ${slug}`) });

afterEach(() => vi.unstubAllGlobals());

describe('the guides beside this one', () => {
  it("come with the guide's own answer, each opening the host's page", async () => {
    answer(guide('sso', { related: [guide('invite'), guide('settings')] }));
    show({ slug: 'sso', guideEndpoint: slug => `/api/onboarding-guides/${slug}` });
    expect(await screen.findByRole('heading', { name: 'More in Phase 1' })).toBeInTheDocument();
    expect(cardOf('invite')).toHaveAttribute('href', '/help-center/onboarding-guides/detail?slug=invite');
    expect(cardOf('invite')).not.toHaveAttribute('target');
    expect(cardOf('settings')).toHaveAttribute('href', '/help-center/onboarding-guides/detail?slug=settings');
  });

  it('are the ones its host hands over', () => {
    show({ initialData: guide('sso'), related: [guide('invite')] });
    expect(cardOf('invite')).toBeInTheDocument();
  });

  it('are left out for a guide alone in its section', async () => {
    answer(guide('sso', { related: [] }));
    show({ slug: 'sso', guideEndpoint: slug => `/api/onboarding-guides/${slug}` });
    expect(await screen.findByRole('heading', { name: 'Guide sso' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: /^More in/ })).not.toBeInTheDocument();
  });
});
