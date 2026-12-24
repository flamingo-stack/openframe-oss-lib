'use client';

import { Fragment, type ReactNode, useRef } from 'react';

import type { SecurityStory } from '../../../types/security-story';
import { beforeYouRunSummary } from '../../../utils/fix-disruption-copy';
import {
  agentActsLine,
  SECURITY_STORY_DISRUPTION_SECTION_ID,
  SECURITY_STORY_DISRUPTION_TITLE,
  SECURITY_STORY_SECTION_TITLES,
} from '../../../utils/security-story-copy';
import { AgentNameText, useAgentIdentityName } from '../../agent-identity';
import { isRelativeHref } from '../../chat/utils/new-tab-rel';
import { PageSection } from '../../layout/page-section';
import { useLoadingScope } from '../../ui/loading-scope';
import { P } from '../../ui/typography';
import { FixDisruptionPanel } from '../fix-disruption/fix-disruption-panel';
import { SecurityStoryActionRail } from './security-story-action-rail';
import { StoryAffects } from './security-story-affects';
import { SecurityStoryEvidenceStrip } from './security-story-evidence-strip';
import { SecurityStoryHeader } from './security-story-header';
import { StoryHelps } from './security-story-helps';
import { SECURITY_STORY_SOURCES_ID, StoryHighlights } from './security-story-highlights';
import { StoryHistory } from './security-story-history';
import {
  securityStoryReaderCopy,
  type SecurityStoryBackButton,
  type SecurityStoryHostFacts,
} from './security-story-host-facts';
import { StoryImpact } from './security-story-impact';
import { StoryItDetails } from './security-story-it-details';
import { SecurityStoryMingoRun } from './security-story-mingo-run';
import { MINGO } from './security-story-mingo-script';
import { StoryParagraph } from './security-story-paragraph';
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
  story: givenStory,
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
  // On a host without the people's pages a path opens nothing: the byline and the timeline link absolute addresses only.
  const story =
    host.checkerPages === false
      ? {
          ...givenStory,
          checkers: givenStory.checkers?.map(checker => ({
            ...checker,
            href: checker.href && !isRelativeHref(checker.href) ? checker.href : null,
          })),
        }
      : givenStory;
  const agentName = useAgentIdentityName(MINGO);
  // The phone's bottom bar: between the meta row and the fix card.
  const metaRef = useRef<HTMLDivElement>(null);
  const railRef = useRef<HTMLDivElement>(null);
  const barVisible = useSecurityStoryPhoneBar({ metaRef, railRef });
  const sources = story.evidence.map(item => ({ item }));
  const copy = securityStoryReaderCopy(host);
  // A site's: it follows the window's scroll and spans the window. In OpenFrame the page scrolls inside the app, and the
  // chat's message box holds that edge.
  const phoneBar = host.runInMingo ? null : <SecurityStoryPhoneActionBar story={story} visible={barVisible} />;

  return (
    <article className="flex w-full flex-col gap-[var(--spacing-system-xl)]">
      <SecurityStoryHeader
        story={story}
        backButton={backButton}
        pdfUrl={host.pdfUrl}
        factCheckPolicyHref={host.factCheckPolicyHref}
        metaRef={metaRef}
      />

      {/* Who it touches, said plainly and always shown (no self-check: readers scan, and steps are never folded). */}
      <PageSection title={SECURITY_STORY_SECTION_TITLES.affects}>
        <StoryAffects story={story} />
      </PageSection>

      <PageSection title={SECURITY_STORY_SECTION_TITLES.happened}>
        <div className="flex flex-col gap-[var(--spacing-system-mf)]">
          <StoryHighlights story={story} />
          {(loading || story.highlights.length === 0) && <StoryParagraph text={story.whatHappened} lines={4} />}
        </div>
      </PageSection>

      <PageSection title={SECURITY_STORY_SECTION_TITLES.cost}>
        <StoryImpact impact={story.impact} disruption={story.fixDisruption} />
      </PageSection>

      <PageSection id="story-steps" title={SECURITY_STORY_SECTION_TITLES.steps}>
        <StorySteps steps={story.steps} />
      </PageSection>

      {/* The downside of the fix, read before anyone applies it: what restarts, stops or cannot be undone. */}
      {(loading || story.fixDisruption) && (
        <PageSection id={SECURITY_STORY_DISRUPTION_SECTION_ID} title={SECURITY_STORY_DISRUPTION_TITLE}>
          <FixDisruptionPanel disruption={story.fixDisruption} />
        </PageSection>
      )}

      {/* Mingo running the same fix, step by step: the shared scripted run, playing while it is on screen. */}
      {(loading || story.script) && (
        <PageSection
          title={
            <>
              Or let <AgentNameText agent={MINGO} /> act on it now
            </>
          }
        >
          <SecurityStoryMingoRun
            script={story.script}
            mcp={host.mcpUrl ? { url: host.mcpUrl, setupHref: host.mcpSetupHref } : undefined}
            loading={loading}
          />
          {story.script && story.fixDisruption && (
            <P data-loading-optional>{beforeYouRunSummary(story.fixDisruption)}</P>
          )}
          {story.script && (
            <P data-loading-optional tone="secondary">
              {agentName ? `${agentActsLine(agentName)} ` : null}The same playbook runs as {story.script.command} in{' '}
              <AgentNameText agent={MINGO} />
              {host.mcpLine ? `, ${host.mcpLine}` : ''}.
            </P>
          )}
        </PageSection>
      )}

      {/* The fix and its actions follow the steps they act on, in the article's one column. */}
      <div ref={railRef}>
        <SecurityStoryActionRail story={story} host={host} />
      </div>

      {/* The posts and reports it rests on: THE sources strip (a home's too). A highlight's [n] scrolls here. */}
      {(loading || sources.length > 0) && (
        <PageSection title="What people are saying">
          <SecurityStoryEvidenceStrip id={SECURITY_STORY_SOURCES_ID} items={sources} loading={loading} />
        </PageSection>
      )}

      {!loading && story.software.length > 0 && (
        <PageSection title={SECURITY_STORY_SECTION_TITLES.software}>
          <div data-loading-optional>
            <StorySoftware software={story.software} />
          </div>
        </PageSection>
      )}

      {!loading && story.helps.length > 0 && (
        <PageSection title={SECURITY_STORY_SECTION_TITLES.helps}>
          <div data-loading-optional>
            <StoryHelps helps={story.helps} />
          </div>
        </PageSection>
      )}

      {!loading && (story.itDetails.length > 0 || story.cveIds.length > 0) && (
        <PageSection title={copy.itDetailsTitle}>
          <div data-loading-optional>
            <StoryItDetails story={story} cveBasePath={host.cveBasePath} cveHref={host.cveHref} />
          </div>
        </PageSection>
      )}

      {!loading && (!!story.checkedBy || story.changes.length > 0) && (
        <PageSection title="How this story was made">
          <div data-loading-optional>
            <StoryHistory story={story} policyHref={host.factCheckPolicyHref} />
          </div>
        </PageSection>
      )}

      {!loading && phoneBar}

      {/* Keyed for the same reason as the release page's slot (a server-built slot crossing the RSC boundary). */}
      <Fragment key="related-content">{relatedContent}</Fragment>
    </article>
  );
}
