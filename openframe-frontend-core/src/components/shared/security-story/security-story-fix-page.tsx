'use client';

/**
 * `<SecurityStoryFixPage>`: "How Mingo fixes it", a page of its own under a story. What happens in three steps, then the
 * examples (a list and the open conversation), and the two ways on: back to the story, or the Fix window. Driven by the
 * story and the host's examples; the lib writes no example.
 */

import type { ReactNode } from 'react';

import { PHONE_FULL_WIDTH_CLASS } from '../../../styles/component-sizes';
import type { SecurityStory, SecurityStoryFixExample } from '../../../types/security-story';
import {
  BACK_TO_STORY_LABEL,
  howAgentFixesLabel,
  howAgentFixesLine,
  SECURITY_STORY_AGENT,
  securityStoryCrumb,
  securityStorySubject,
  tryAgentLabel,
} from '../../../utils/security-story-copy';
import { useAgentIdentityName } from '../../agent-identity';
import { Arrow01LeftIcon } from '../../icons-v2-generated/arrows/arrow-01-left-icon';
import { ArticleDetailLayout } from '../../layout/article-detail-layout';
import { PageTitleHeader } from '../../layout/page-title-header';
import { Button } from '../../ui/button';
import { useLoadingScope } from '../../ui/loading-scope';
import { P } from '../../ui/typography';
import { FixWithMingoButton } from './fix-with-mingo-button';
import { SecurityStoryFixExamples, FIX_EXAMPLES_SKELETON_COUNT } from './security-story-fix-examples';
import { SecurityStoryFixSteps } from './security-story-fix-steps';
import type { SecurityStoryFixHost, SecurityStoryHostFacts } from './security-story-host-facts';
import { SECURITY_STORY_WIDTH_CLASS, storyParents } from './security-story-page-frame';

export interface SecurityStoryFixPageProps {
  story: SecurityStory;
  /** The address of the story's own page. */
  storyHref: string;
  examples: readonly SecurityStoryFixExample[];
  host: SecurityStoryFixHost & Pick<SecurityStoryHostFacts, 'disclosure'>;
  /** Host slot below the page (the story's FAQ). */
  relatedContent?: ReactNode;
}

/** The lines the title ("How Mingo fixes <product>") and the sentence under it usually take. */
const TITLE_LINES = { phone: 2, md: 1, lg: 1 } as const;
const LINE_LINES = { phone: 3, md: 1, lg: 1 } as const;
export function SecurityStoryFixPage({ story, storyHref, examples, host, relatedContent }: SecurityStoryFixPageProps) {
  const agentName = useAgentIdentityName(SECURITY_STORY_AGENT) ?? '';
  const loading = useLoadingScope();
  const subject = securityStorySubject(story);
  const count = loading ? FIX_EXAMPLES_SKELETON_COUNT : examples.length;
  return (
    <ArticleDetailLayout contentClassName={SECURITY_STORY_WIDTH_CLASS}>
      <div className="flex min-w-0 flex-col gap-[var(--spacing-system-xl)]">
        <PageTitleHeader
          parents={[...storyParents(), { label: securityStoryCrumb(story), href: storyHref, loading }]}
          current={howAgentFixesLabel(agentName)}
          title={howAgentFixesLabel(agentName, subject)}
          line={howAgentFixesLine(agentName, count)}
          loading={!agentName}
          titleLines={TITLE_LINES}
          lineLines={LINE_LINES}
        />
        <SecurityStoryFixSteps agentName={agentName} subject={subject} />
        <SecurityStoryFixExamples examples={examples} />
        <div className="flex flex-col gap-[var(--spacing-system-mf)] content-md:flex-row content-md:flex-wrap content-md:items-center">
          {/* The way on is the accent button (`FixWithMingoButton`'s default); the way back is outlined. */}
          <Button
            variant="outline"
            href={storyHref}
            leftIcon={<Arrow01LeftIcon size={20} />}
            className={PHONE_FULL_WIDTH_CLASS}
          >
            {BACK_TO_STORY_LABEL}
          </Button>
          <FixWithMingoButton story={story} {...host} label={tryAgentLabel} className={PHONE_FULL_WIDTH_CLASS} />
          {host.disclosure && (
            <P tone="secondary" data-loading-optional>
              {host.disclosure}
            </P>
          )}
        </div>
        {relatedContent}
      </div>
    </ArticleDetailLayout>
  );
}
