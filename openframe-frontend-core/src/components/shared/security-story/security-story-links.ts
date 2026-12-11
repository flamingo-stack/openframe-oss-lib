/**
 * The addresses a security story page builds: the "try OpenFrame" link with its campaign tags, and the emails a reader
 * sends (the steps to their IT person, the question to their IT provider, the check to their own computer). Pure, so
 * the page, the Fix dialog and the tests read one copy.
 */

import type { SecurityStory, SecurityStoryMessage } from '../../../types/security-story';
import { FIX_WITH_MINGO_LABEL } from '../../../utils/security-story-copy';

/** A ready-to-send message's `{link}` slot, filled with the story's own address. */
export function fillStoryLink(body: string, storyUrl: string): string {
  return body.split('{link}').join(storyUrl);
}

/**
 * Where "try OpenFrame free" goes for this story: the host's download page, tagged with the host's source tag (the site
 * the reader came from) and the story's slug.
 */
export function storyTryFreeUrl(downloadUrl: string, slug: string, sourceTag: string): string {
  const tags = `utm_source=${encodeURIComponent(sourceTag)}&utm_medium=story&utm_campaign=${encodeURIComponent(slug)}`;
  return `${downloadUrl}${downloadUrl.includes('?') ? '&' : '?'}${tags}`;
}

function mailto(to: string, subject: string, body: string): string {
  return `mailto:${to}?subject=${encodeURIComponent(subject)}&body=${encodeURIComponent(body)}`;
}

/** The steps as plain text: one numbered line each, then who does it. */
export function storyStepsText(story: Pick<SecurityStory, 'steps'>): string {
  return story.steps.map((s, i) => `${i + 1}. ${s.action}\n   ${s.who}`).join('\n');
}

/** "Email the steps to my IT person": the story, its address and its steps. */
export function stepsMailto(story: Pick<SecurityStory, 'title' | 'url' | 'steps'>): string {
  return mailto(
    '',
    `Security: ${story.title}`,
    `Can you check this for us today?\n\n${story.title}\n${story.url}\n\nWhat to do:\n${storyStepsText(story)}\n`,
  );
}

/** The message for the IT provider, when the story has one. */
export function providerMessage(story: Pick<SecurityStory, 'messages'>): SecurityStoryMessage | null {
  return story.messages.find(m => m.audience === 'it_provider') ?? null;
}

/** "My IT provider runs our computers": the story's message for the provider, its link filled in. */
export function providerMailto(story: Pick<SecurityStory, 'title' | 'url' | 'messages' | 'steps'>): string {
  const message = providerMessage(story);
  const body = message
    ? fillStoryLink(message.body, story.url)
    : `A security problem was reported: ${story.url}. Can you check whether we are affected, and tell me by end of day what you did?`;
  return mailto('', `Security: ${story.title}`, `${body}\n\nWhat to do:\n${storyStepsText(story)}\n`);
}

/** "Send this check to my computer" (a phone): the story's address, to open on the work computer. */
export function selfCheckMailto(story: Pick<SecurityStory, 'title' | 'url'>): string {
  return mailto(
    '',
    `Check on my work computer: ${story.title}`,
    `Open this on your work computer and use ${FIX_WITH_MINGO_LABEL}:\n${story.url}\n`,
  );
}
