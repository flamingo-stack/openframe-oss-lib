import { describe, expect, it } from 'vitest';
import type { SecurityStoryFixExample, SecurityStoryScript } from '../../../../types/security-story';
import { mingoRunConversation } from '../security-story-mingo-script';

const script: SecurityStoryScript = {
  command: '/opensec geoserver',
  prompt: 'Fix it',
  asksFor: '',
  steps: [
    { text: 'Find it', waitsForOk: false },
    { text: 'Fix it', waitsForOk: true },
  ],
  example: 'Two servers fixed.',
};
const demo: SecurityStoryFixExample = {
  id: 'own',
  company: 'Logistics company',
  size: null,
  askedBy: { name: 'Nora Quill' },
  approvedBy: { name: 'Theo Marsh' },
  minutes: 6,
  result: 'fixed',
  conversation: {
    id: 'own',
    greeting: 'Hello Nora.',
    request: 'Is our map server at risk?',
    reply: 'I will look.',
    run: { title: 'Fix GeoServer', steps: script.steps },
    approval: { question: 'Update both now?', approvedBy: 'Theo Marsh' },
    outcome: 'Both are done.',
  },
};

describe('the conversation a story window plays', () => {
  it('is the one written for the story, asked with the story command', () => {
    expect(mingoRunConversation({ ...script, demo }, 'A story')).toEqual({
      ...demo.conversation,
      request: '/opensec geoserver',
    });
  });

  it('keeps the person’s own words when the story has no command', () => {
    expect(mingoRunConversation({ ...script, command: '', demo }, 'A story').request).toBe(
      'Is our map server at risk?',
    );
  });

  it('is the story’s steps and sample report until one is written', () => {
    const run = mingoRunConversation(script, 'A story');
    expect(run.run).toEqual({ title: 'A story', steps: script.steps });
    expect(run.outcome).toContain('Two servers fixed.');
  });
});
