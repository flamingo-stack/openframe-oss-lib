import { describe, expect, it } from 'vitest';
import type { SecurityStory } from '../../types/security-story';
import { securityStoryAgentFixHref } from '../security-story-url';

const steps = [{ text: 'Update it' }] as unknown as SecurityStory['steps'];
const script = { command: '/opensec a', steps: [{ text: 'Find it', waitsForOk: false }] } as SecurityStory['script'];

describe('securityStoryAgentFixHref', () => {
  it('opens the steps on the story’s page where there is no page for it', () => {
    expect(securityStoryAgentFixHref({ script, steps }, '/stories/a')).toBe('/stories/a#story-steps');
    expect(securityStoryAgentFixHref({ script: null, steps }, '/stories/a')).toBe('/stories/a#story-steps');
  });
  it('replaces an anchor the address already has', () => {
    expect(securityStoryAgentFixHref({ script, steps }, 'https://x.ai/stories/a?ref=1#top')).toBe(
      'https://x.ai/stories/a?ref=1#story-steps',
    );
  });
  it('opens the story’s own page for it on a host that says it has those', () => {
    const fixPage = { fixPage: true };
    expect(securityStoryAgentFixHref({ script, steps }, '/stories/a', fixPage)).toBe('/stories/a/fix');
    expect(securityStoryAgentFixHref({ script, steps }, 'https://x.ai/stories/a?ref=1#top', fixPage)).toBe(
      'https://x.ai/stories/a/fix',
    );
    // Nothing for the assistant to run: the steps a person takes.
    expect(securityStoryAgentFixHref({ script: null, steps }, '/stories/a', fixPage)).toBe('/stories/a#story-steps');
  });
  it('is no address for a withdrawn story, on any host', () => {
    expect(securityStoryAgentFixHref({ script, steps, withdrawn: true }, '/stories/a')).toBeNull();
    expect(securityStoryAgentFixHref({ script, steps, withdrawn: true }, '/stories/a', { fixPage: true })).toBeNull();
  });
  it('is no address for a story with nothing to fix', () => {
    expect(securityStoryAgentFixHref({ script: null, steps: [] }, '/stories/a')).toBeNull();
  });
});
