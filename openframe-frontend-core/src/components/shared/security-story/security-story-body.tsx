'use client';

import { Fragment, type ReactNode, useRef } from 'react';

import { SECURITY_STORY_DOCUMENT_TYPE, type SecurityStory } from '../../../types/security-story';
import { beforeYouRunSummary } from '../../../utils/fix-disruption-copy';
import {
  agentActsLine,
  seeHowAgentFixesLabel,
  SECURITY_STORY_AGENT_SECTION_ID,
  SECURITY_STORY_DISRUPTION_SECTION_ID,
  SECURITY_STORY_DISRUPTION_TITLE,
  SECURITY_STORY_SECTION_TITLES,
  SECURITY_STORY_STEPS_SECTION_ID,
} from '../../../utils/security-story-copy';
import { hasSecurityStoryFixPage, securityStoryFixPageHref } from '../../../utils/security-story-url';
import { AgentNameText, useAgentIdentityName } from '../../agent-identity';
import { useContentCardLink } from '../../chat/entity-cards/use-content-card-link';
import { PageSection } from '../../layout/page-section';
import { MingoLink } from '../../mingo-link';
import { useLoadingScope } from '../../ui/loading-scope';
import { P } from '../../ui/typography';
import { FixDisruptionPanel } from '../fix-disruption/fix-disruption-panel';
import { FixWithMingoNote } from './fix-with-mingo-note';
import { SecurityStoryActionRail } from './security-story-action-rail';
import { StoryAffects } from './security-story-affects';
import { SecurityStoryEvidenceStrip } from './security-story-evidence-strip';
import { SecurityStoryHeader } from './security-story-header';
import { SECURITY_STORY_SOURCES_ID, StoryHighlights } from './security-story-highlights';
import { StoryHistory } from './security-story-history';
import {
  securityStoryBackHref,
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
 * The page's columns: the article beside the fix card, or one column where there is no room for both. The article is two
 * runs of sections, so in one column the card stands between them, right after the steps it acts on.
 */
const COLUMNS_CLASS =
  'grid min-w-0 grid-cols-1 gap-[var(--spacing-system-xxl)] content-lg:grid-cols-[minmax(0,800px)_360px] content-lg:grid-rows-[auto_1fr] content-lg:justify-between content-lg:gap-x-[var(--spacing-system-xlf)]';
const SECTIONS_CLASS = 'flex min-w-0 flex-col gap-[var(--spacing-system-xxl)]';
/** Under the site's header while the article scrolls, only in a window tall enough to hold the whole card. */
const STICKY_CARD_CLASS = '[@media(min-height:600px)]:content-lg:sticky [@media(min-height:600px)]:content-lg:top-24';

/**
 * The body of a story page: the header, then the article (how to fix it, the assistant doing it, who it affects, what
 * happened, what it could cost, what fixing it disrupts, the sources and the details) beside the fix card, which stays in
 * view while the article is read. On a phone a bottom bar carries one action while neither the facts row nor the fix card
 * is on screen.
 */
export function SecurityStoryBody({
  story,
  backButton,
  breadcrumbs = false,
  host,
  relatedContent,
}: {
  story: SecurityStory;
  backButton?: SecurityStoryBackButton;
  /** The page is a site's own: its header says where it stands with a trail of links. */
  breadcrumbs?: boolean;
  host: SecurityStoryHostFacts;
  relatedContent?: ReactNode;
}) {
  const loading = useLoadingScope();
  const agentName = useAgentIdentityName(MINGO);
  // The phone's bottom bar: between the facts row and the fix card.
  const metaRef = useRef<HTMLDivElement>(null);
  const railRef = useRef<HTMLDivElement>(null);
  const barVisible = useSecurityStoryPhoneBar({ metaRef, railRef });
  const sources = story.evidence.map(item => ({ item }));
  const copy = securityStoryReaderCopy(host);
  // The story's own address on this host, which its "How Mingo fixes it" page is under.
  const link = useContentCardLink({
    type: SECURITY_STORY_DOCUMENT_TYPE,
    slug: story.slug,
    basePath: securityStoryBackHref(backButton),
    url: story.url,
  });
  const fixHref =
    !loading && host.fixPage && hasSecurityStoryFixPage(story) ? securityStoryFixPageHref(link.href) : null;
  // A site's: it follows the window's scroll and spans the window. In OpenFrame the page scrolls inside the app, and the
  // chat's message box holds that edge.
  const phoneBar = host.runInMingo ? null : <SecurityStoryPhoneActionBar story={story} visible={barVisible} />;

  return (
    <article className="flex w-full flex-col gap-[var(--spacing-system-xl)]">
      <SecurityStoryHeader
        story={story}
        backButton={backButton}
        breadcrumbs={breadcrumbs}
        pdfUrl={host.pdfUrl}
        factCheckPolicyHref={host.factCheckPolicyHref}
        metaRef={metaRef}
      />

      <div className={COLUMNS_CLASS}>
        <div className={SECTIONS_CLASS}>
          <PageSection id={SECURITY_STORY_STEPS_SECTION_ID} title={SECURITY_STORY_SECTION_TITLES.steps}>
            <StorySteps steps={story.steps} />
          </PageSection>

          {/* The assistant running the same fix, step by step: the shared scripted run, playing while it is on screen. */}
          {(loading || story.script) && (
            <PageSection
              id={SECURITY_STORY_AGENT_SECTION_ID}
              title={
                <>
                  Or let <AgentNameText agent={MINGO} /> act on it now
                </>
              }
            >
              <SecurityStoryMingoRun
                script={story.script}
                title={story.title}
                mcp={host.mcpUrl ? { url: host.mcpUrl, setupHref: host.mcpSetupHref } : undefined}
                loading={loading}
              />
              {story.script && story.fixDisruption && (
                <P data-loading-optional>{beforeYouRunSummary(story.fixDisruption)}</P>
              )}
              {/* What the assistant is and costs, and that every step works without it: said to a site's reader. In
                  OpenFrame it is beside the story, so only what it does is. */}
              {!host.runInMingo && <FixWithMingoNote priceLine={host.priceLine} disclosure={host.disclosure} />}
              {story.script && (
                <P data-loading-optional tone="secondary">
                  {host.runInMingo && agentName ? `${agentActsLine(agentName)} ` : null}The same playbook runs as{' '}
                  {story.script.command} in <AgentNameText agent={MINGO} />
                  {host.mcpLine ? `, ${host.mcpLine}` : ''}.
                </P>
              )}
              {fixHref && <MingoLink href={fixHref}>{seeHowAgentFixesLabel}</MingoLink>}
            </PageSection>
          )}
        </div>

        <div className="min-w-0 content-lg:col-start-2 content-lg:row-span-2 content-lg:row-start-1">
          <div ref={railRef} className={STICKY_CARD_CLASS}>
            <SecurityStoryActionRail story={story} host={host} fixHref={fixHref} />
          </div>
        </div>

        <div className={SECTIONS_CLASS}>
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

          {/* The downside of the fix, read before anyone applies it: what restarts, stops or cannot be undone. */}
          {(loading || story.fixDisruption) && (
            <PageSection id={SECURITY_STORY_DISRUPTION_SECTION_ID} title={SECURITY_STORY_DISRUPTION_TITLE}>
              <FixDisruptionPanel disruption={story.fixDisruption} />
            </PageSection>
          )}

          {/* The posts and reports it rests on: THE sources strip (a home's too). A highlight's [n] scrolls here. */}
          {(loading || sources.length > 0) && (
            <PageSection title={SECURITY_STORY_SECTION_TITLES.sources}>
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

          {!loading && (story.itDetails.length > 0 || story.cveIds.length > 0) && (
            <PageSection title={copy.itDetailsTitle}>
              <div data-loading-optional>
                <StoryItDetails story={story} cveBasePath={host.cveBasePath} cveHref={host.cveHref} />
              </div>
            </PageSection>
          )}

          {!loading && (!!story.checkedBy || story.changes.length > 0) && (
            <PageSection title={SECURITY_STORY_SECTION_TITLES.history}>
              <div data-loading-optional>
                <StoryHistory story={story} policyHref={host.factCheckPolicyHref} />
              </div>
            </PageSection>
          )}
        </div>
      </div>

      {!loading && phoneBar}

      {/* Keyed for the same reason as the release page's slot (a server-built slot crossing the RSC boundary). */}
      <Fragment key="related-content">{relatedContent}</Fragment>
    </article>
  );
}
