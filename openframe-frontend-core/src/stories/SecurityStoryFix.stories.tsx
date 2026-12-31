import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import { AgentIdentityProvider } from '../components/agent-identity';
import { FIX_EXAMPLES, STORY } from '../components/shared/security-story/__tests__/fixtures';
import { FixWithMingoDialog } from '../components/shared/security-story/fix-with-mingo-dialog';
import { SecurityStoryDetailPage } from '../components/shared/security-story/security-story-detail-page';
import { SecurityStoryFixPage } from '../components/shared/security-story/security-story-fix-page';
import { LoadingScope } from '../components/ui/loading-scope';
import { LAUNCH_OPENFRAME_LABEL } from '../utils/security-story-copy';

const HOST = {
  downloadUrl: 'https://www.flamingo.run/download',
  sourceTag: 'opensec',
  priceLine: 'Free for 14 days, then $1 per computer a month.',
  trialDays: 14,
  disclosure: 'Every step works without OpenFrame.',
  fixPage: true,
};

/** A security story's page, its "How Mingo fixes it" page and the window that opens OpenFrame, in every form they take. */
const meta = {
  title: 'Security stories/Fix with Mingo',
  parameters: { layout: 'fullscreen' },
  decorators: [
    Story => (
      <AgentIdentityProvider icons={{ mingo: { name: 'mingo', agentName: 'Mingo' } }}>
        <Story />
      </AgentIdentityProvider>
    ),
  ],
} satisfies Meta;
export default meta;
type Story = StoryObj;

const phone = { globals: { viewport: { value: 'mobile1' } } } satisfies Partial<Story>;
const dialog = (story: typeof STORY) => (
  <FixWithMingoDialog
    open
    onClose={() => undefined}
    story={story}
    priceLine={HOST.priceLine}
    trialDays={HOST.trialDays}
    downloadUrl={HOST.downloadUrl}
    sourceTag={HOST.sourceTag}
  />
);
const LONG_STORY = STORY.script && {
  ...STORY,
  script: {
    ...STORY.script,
    steps: Array.from({ length: 14 }, (_, i) => ({
      text: `Check group ${i + 1} of the computers for the affected version and note which of them can be reached from outside.`,
      waitsForOk: i === 13,
    })),
  },
};

export const StoryPage: Story = { render: () => <SecurityStoryDetailPage initialData={STORY} host={HOST} /> };
export const StoryPagePhone: Story = { ...StoryPage, ...phone };
export const StoryPageWithdrawn: Story = {
  render: () => (
    <SecurityStoryDetailPage
      initialData={{ ...STORY, withdrawn: true, correctionNote: 'The maker showed the report was mistaken.' }}
      host={HOST}
    />
  ),
};
export const StoryPageNoCost: Story = {
  render: () => (
    <SecurityStoryDetailPage
      initialData={{
        ...STORY,
        impact: { money: null, time: null, data: STORY.impact.data, law: null, note: null, revenueBands: [] },
      }}
      host={HOST}
    />
  ),
};
export const StoryPageLoading: Story = {
  render: () => (
    <LoadingScope>
      <SecurityStoryDetailPage initialData={STORY} host={HOST} />
    </LoadingScope>
  ),
};
export const FixPage: Story = {
  render: () => (
    <SecurityStoryFixPage
      story={STORY}
      breadcrumbs={[
        { label: 'Home', href: '/' },
        { label: 'Stories', href: '/stories' },
      ]}
      storyHref="/stories/a"
      examples={FIX_EXAMPLES}
      host={HOST}
    />
  ),
};
export const FixPagePhone: Story = { ...FixPage, ...phone };
export const FixPageLoading: Story = { render: () => <LoadingScope>{FixPage.render?.({}, {} as never)}</LoadingScope> };
export const Window: Story = { render: () => dialog(STORY) };
export const WindowPhone: Story = { ...Window, ...phone };
export const WindowManySteps: Story = { render: () => dialog(LONG_STORY ?? STORY) };
/** Presses "Launch OpenFrame" as a person does, without leaving Storybook for the app. */
const launch: Story['play'] = () => {
  const link = [...document.querySelectorAll<HTMLElement>('[role="dialog"] a, [role="dialog"] button')].find(
    el => el.textContent?.trim() === LAUNCH_OPENFRAME_LABEL,
  );
  link?.addEventListener('click', event => event.preventDefault(), { once: true });
  link?.click();
};
/** The app was asked to open; a moment later, with nothing opened, the window offers the ways that are left. */
export const WindowOpening: Story = { ...Window, play: launch };
/** A phone has no app to open, so it is told at once. */
export const WindowFallbackPhone: Story = { ...WindowPhone, play: launch };
