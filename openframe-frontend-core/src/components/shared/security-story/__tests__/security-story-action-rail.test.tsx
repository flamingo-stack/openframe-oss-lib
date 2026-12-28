import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { SecurityStory } from '../../../../types/security-story';
import { AgentIdentityProvider } from '../../../agent-identity';
import { LoadingWhen } from '../../../ui/loading-scope';
import { SecurityStoryActionRail } from '../security-story-action-rail';
import { EMPTY_SECURITY_STORY } from '../security-story-empty';
import { STORY } from './fixtures';

const view = (story: SecurityStory, loading: boolean) => (
  <AgentIdentityProvider icons={{ mingo: { name: 'mingo', agentName: 'Mingo' } }}>
    <LoadingWhen loading={loading}>
      <SecurityStoryActionRail
        story={story}
        host={{ downloadUrl: 'https://f.test/download', sourceTag: 'site-a', fixPage: true }}
      />
    </LoadingWhen>
  </AgentIdentityProvider>
);

describe('SecurityStoryActionRail', () => {
  it('offers nothing to press before the story is read, then the fix and the page that shows it', () => {
    const { rerender } = render(view(EMPTY_SECURITY_STORY, true));
    expect(screen.getByRole('complementary', { name: 'What to do now' })).toBeInTheDocument();
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
    expect(screen.queryByRole('link')).not.toBeInTheDocument();
    rerender(view(STORY, false));
    expect(screen.getByRole('button', { name: 'Fix with OpenFrame Mingo' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'See how Mingo fixes it' })).toHaveAttribute(
      'href',
      expect.stringMatching(new RegExp(`/${STORY.slug}/fix$`)),
    );
  });
});
