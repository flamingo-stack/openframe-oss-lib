import { describe, expect, it } from 'vitest';
import type { SecurityStory } from '../../types/security-story';
import { securityStoryAgentFixHref } from '../security-story-url';

const steps = [{ text: 'Update it' }] as unknown as SecurityStory['steps'];
const script = { command: '/opensec a' } as SecurityStory['script'];

describe('securityStoryAgentFixHref', () => {
  it('opens the assistant’s run, else the steps a person takes', () => {
    expect(securityStoryAgentFixHref({ script, steps }, '/stories/a')).toBe('/stories/a#story-agent');
    expect(securityStoryAgentFixHref({ script: null, steps }, '/stories/a')).toBe('/stories/a#story-steps');
  });
  it('replaces an anchor the address already has', () => {
    expect(securityStoryAgentFixHref({ script, steps }, 'https://x.ai/stories/a?ref=1#top')).toBe(
      'https://x.ai/stories/a?ref=1#story-agent',
    );
  });
  it('is no address for a story with nothing to fix', () => {
    expect(securityStoryAgentFixHref({ script: null, steps: [] }, '/stories/a')).toBeNull();
  });
});
