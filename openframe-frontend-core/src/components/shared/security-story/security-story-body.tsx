'use client';

import { Fragment, type ReactNode, useRef } from 'react';

import type { SecurityStory } from '../../../types/security-story';
import {
  securityStoryBeforeYouRunSummary,
  SECURITY_STORY_DISRUPTION_SECTION_ID,
  SECURITY_STORY_DISRUPTION_TITLE,
  SECURITY_STORY_SECTION_TITLES,
} from '../../../utils/security-story-copy';
import { securityStoryMingoCommand } from '../../../utils/security-story-url';
import { useLoadingScope } from '../../ui/loading-scope';
import { SecurityStoryActionRail } from './security-story-action-rail';
import { StoryAffects } from './security-story-affects';
import { SecurityStoryEvidenceStrip } from './security-story-evidence-strip';
import { SECURITY_STORY_SECONDARY_CLASS } from './security-story-figures';
import { StoryFixDisruption } from './security-story-fix-disruption';
import { SecurityStoryHeader } from './security-story-header';
import { StoryHelps } from './security-story-helps';
import { SECURITY_STORY_SOURCES_ID, StoryHighlights } from './security-story-highlights';
import { StoryHistory } from './security-story-history';
import type { SecurityStoryBackButton, SecurityStoryHostFacts } from './security-story-host-facts';
import { StoryImpact } from './security-story-impact';
import { StoryItDetails } from './security-story-it-details';
import { SecurityStoryMingoRun } from './security-story-mingo-run';
import { StoryParagraph } from './security-story-paragraph';
import { StoryPart } from './security-story-part';
import { SecurityStoryPhoneActionBar } from './security-story-phone-action-bar';
import { StorySoftware } from './security-story-software';
import { StorySteps } from './security-story-steps';
import { useSecurityStoryPhoneBar } from './use-security-story-phone-bar';

/**
 * The article of a story page, in ONE centred column: the header, then "Does this affect you?", what happened, what it
 * could cost, what to do, Mingo doing it, the fix card, the sources, and the folded details. On a phone a bottom bar
 * carries the stage's one action while neither the meta row nor the fix card is on screen.
 */
export function SecurityStoryBody({
  story,
  backButton,
  host,
  relatedContent,
}: {
  story: SecurityStory;
  backButton?: SecurityStoryBackButton;
  host: SecurityStoryHostFacts;
  relatedContent?: ReactNode;
}) {
  const loading = useLoadingScope();
  // The phone's bottom bar: between the meta row and the fix card.
  const metaRef = useRef<HTMLDivElement>(null);
  const railRef = useRef<HTMLDivElement>(null);
  const barVisible = useSecurityStoryPhoneBar({ metaRef, railRef });
  const sources = story.evidence.map(item => ({ item }));

  return (
    <article className="flex w-full flex-col gap-[var(--spacing-system-xl)]">
      <SecurityStoryHeader story={story} backButton={backButton} pdfUrl={host.pdfUrl} metaRef={metaRef} />

      {/* Who it touches, said plainly and always shown (no self-check: readers scan, and steps are never folded). */}
      <StoryPart title={SECURITY_STORY_SECTION_TITLES.affects}>
        <StoryAffects story={story} />
      </StoryPart>

      <StoryPart title={SECURITY_STORY_SECTION_TITLES.happened}>
        <div className="flex flex-col gap-[var(--spacing-system-mf)]">
          <StoryHighlights story={story} />
          {(loading || story.highlights.length === 0) && <StoryParagraph text={story.whatHappened} lines={4} />}
        </div>
      </StoryPart>

      <StoryPart title={SECURITY_STORY_SECTION_TITLES.cost}>
        <StoryImpact impact={story.impact} disruption={story.fixDisruption} />
      </StoryPart>

      <StoryPart id="story-steps" title={SECURITY_STORY_SECTION_TITLES.steps}>
        <StorySteps steps={story.steps} />
      </StoryPart>

      {/* The downside of the fix, read before anyone applies it: what restarts, stops or cannot be undone. */}
      {(loading || story.fixDisruption) && (
        <StoryPart id={SECURITY_STORY_DISRUPTION_SECTION_ID} title={SECURITY_STORY_DISRUPTION_TITLE}>
          <StoryFixDisruption disruption={story.fixDisruption} />
        </StoryPart>
      )}

      {/* Mingo running the same fix, step by step: the shared scripted run, playing while it is on screen. */}
      {(loading || story.script) && (
        <StoryPart title="Or let Mingo do it">
          <SecurityStoryMingoRun
            slug={story.slug}
            script={story.script}
            mcp={host.mcpUrl ? { storyId: story.id, url: host.mcpUrl, setupHref: host.mcpSetupHref } : undefined}
            loading={loading}
          />
          {story.script && story.fixDisruption && (
            <p data-loading-optional className="text-ods-text-primary text-h6">
              {securityStoryBeforeYouRunSummary(story.fixDisruption)}
            </p>
          )}
          {story.script && (
            <p data-loading-optional className={SECURITY_STORY_SECONDARY_CLASS}>
              Nothing changes until you approve the steps that wait for your OK. The same prompt runs as{' '}
              {securityStoryMingoCommand(story.slug)} in Mingo{host.mcpLine ? `, ${host.mcpLine}` : ''}.
            </p>
          )}
        </StoryPart>
      )}

      {/* The fix and its actions follow the steps they act on, in the article's one column. */}
      <div ref={railRef}>
        <SecurityStoryActionRail story={story} host={host} />
      </div>

      {/* The posts and reports it rests on: THE sources strip (a home's too). A highlight's [n] scrolls here. */}
      {(loading || sources.length > 0) && (
        <StoryPart title="What people are saying">
          <SecurityStoryEvidenceStrip id={SECURITY_STORY_SOURCES_ID} items={sources} loading={loading} />
        </StoryPart>
      )}

      {!loading && (story.software.length > 0 || story.helps.length > 0) && (
        <StoryPart title="Software in this story">
          <div className="flex flex-col gap-[var(--spacing-system-l)]" data-loading-optional>
            {story.software.length > 0 && (
              <StorySoftware software={story.software} marginReportHref={host.marginReportHref} />
            )}
            {story.helps.length > 0 && <StoryHelps helps={story.helps} />}
          </div>
        </StoryPart>
      )}

      {!loading && (story.itDetails.length > 0 || story.cveIds.length > 0) && (
        <StoryPart title={SECURITY_STORY_SECTION_TITLES.itDetails}>
          <div data-loading-optional>
            <StoryItDetails story={story} />
          </div>
        </StoryPart>
      )}

      {!loading && (!!story.checkedBy || story.changes.length > 0) && (
        <StoryPart title="How this story was made">
          <div data-loading-optional>
            <StoryHistory story={story} />
          </div>
        </StoryPart>
      )}

      {!loading && <SecurityStoryPhoneActionBar story={story} visible={barVisible} />}

      {/* Keyed for the same reason as the release page's slot (a server-built slot crossing the RSC boundary). */}
      <Fragment key="related-content">{relatedContent}</Fragment>
    </article>
  );
}
