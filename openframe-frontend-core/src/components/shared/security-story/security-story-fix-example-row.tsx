'use client';

import type { SecurityStoryFixExample } from '../../../types/security-story';
import { fixExampleCompanyLine, SECURITY_STORY_AGENT } from '../../../utils/security-story-copy';
import { DemoPersonFace } from '../../chat/demo-person-face';
import { TextLinesByBreakpointSkeleton, TextLineSkeleton } from '../../loading/unified-skeleton';
import { Span } from '../../ui/typography';
import { SecurityStoryFixResult } from './security-story-fix-result';

/** The lines a request usually takes in the list: it wraps where the list is the narrow column beside the conversation. */
const REQUEST_LINES = { phone: 2, md: 1, lg: 2 } as const;

/** One example in the list: who asks, the kind of company, what it asked, how it ended and how long it took. */
export function SecurityStoryFixExampleRow({ example }: { example?: SecurityStoryFixExample }) {
  return (
    <span className="flex min-w-0 items-start gap-[var(--spacing-system-sf)]">
      <DemoPersonFace person={example?.askedBy} agent={SECURITY_STORY_AGENT} sizePx={32} />
      {example ? (
        <span className="flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-xsf)]">
          <Span tone="inherit">{fixExampleCompanyLine(example)}</Span>
          <Span tone="inherit" size="h4">
            &ldquo;{example.conversation.request}&rdquo;
          </Span>
          <span className="flex items-center gap-[var(--spacing-system-xsf)]">
            <SecurityStoryFixResult example={example} />
            {example.minutes !== null && <Span tone="secondary">{example.minutes} min</Span>}
          </span>
        </span>
      ) : (
        <span className="flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-xsf)]">
          <TextLineSkeleton type="h6" as="span" className="w-3/4" />
          <TextLinesByBreakpointSkeleton type="h4" as="span" lines={REQUEST_LINES} />
          <SecurityStoryFixResult />
        </span>
      )}
    </span>
  );
}
