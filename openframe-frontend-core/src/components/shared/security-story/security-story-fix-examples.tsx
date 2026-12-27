'use client';

import { useId, useState } from 'react';

import type { SecurityStoryFixExample } from '../../../types/security-story';
import { cn } from '../../../utils/cn';
import { FIX_EXAMPLE_RESULTS, FIX_EXAMPLES_DISCLAIMER, SECURITY_STORY_AGENT } from '../../../utils/security-story-copy';
import { useAgentIdentityName } from '../../agent-identity';
import { DemoConversation } from '../../chat/demo-conversation';
import { TextLinesByBreakpointSkeleton, TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { StatusBadge } from '../../ui/status-badge';
import { P, Span } from '../../ui/typography';
import { VerticalTabList, verticalTabId } from '../../ui/vertical-tab-list';

/** The examples drawn while they are read: one per way it can end. */
export const FIX_EXAMPLES_SKELETON_COUNT = Object.keys(FIX_EXAMPLE_RESULTS).length;

const companyLine = ({ company, size }: Pick<SecurityStoryFixExample, 'company' | 'size'>): string =>
  [company, size].filter(Boolean).join(', ');

/** A role inside a sentence: "the office manager", "the IT lead" (letters that stand for words keep their case). */
const roleInSentence = (role: string): string =>
  `the ${/^[A-Z][a-z]/.test(role) ? role.charAt(0).toLowerCase() + role.slice(1) : role}`;

/** "6 minutes. Asked by the office manager, approved by the IT lead" */
function headLine({ minutes, askedBy, approvedBy }: SecurityStoryFixExample): string {
  const people = `Asked by ${roleInSentence(askedBy)}${approvedBy ? `, approved by ${roleInSentence(approvedBy)}` : ''}`;
  return minutes ? `${minutes} ${minutes === 1 ? 'minute' : 'minutes'}. ${people}` : people;
}

function ResultTag({ result }: Pick<SecurityStoryFixExample, 'result'>) {
  const { label, colorScheme } = FIX_EXAMPLE_RESULTS[result];
  return <StatusBadge text={label} colorScheme={colorScheme} className="shrink-0" />;
}

/** The lines a request usually takes in the list: it wraps where the list is the narrow column beside the conversation. */
const REQUEST_LINES = { phone: 1, md: 1, lg: 2 } as const;

/** One example in the list: the kind of company, what it asked, how it ended and how long it took. */
function ExampleRow({ example }: { example?: SecurityStoryFixExample }) {
  if (!example)
    return (
      <span className="flex min-w-0 flex-col gap-[var(--spacing-system-xsf)]">
        <TextLineSkeleton type="h6" as="span" className="w-3/4" />
        <TextLinesByBreakpointSkeleton type="h4" as="span" lines={REQUEST_LINES} />
        <StatusBadge text="" loading className="w-24" />
      </span>
    );
  return (
    <span className="flex min-w-0 flex-col gap-[var(--spacing-system-xsf)]">
      <Span tone="inherit">{companyLine(example)}</Span>
      <Span tone="inherit" size="h4">
        &ldquo;{example.conversation.request}&rdquo;
      </Span>
      <span className="flex items-center gap-[var(--spacing-system-xsf)]">
        <ResultTag result={example.result} />
        {example.minutes !== null && <Span tone="secondary">{example.minutes} min</Span>}
      </span>
    </span>
  );
}

/** What the open example draws while it is read. */
const NO_CONVERSATION = { id: '', request: null, reply: null, run: null, approval: null, outcome: null };

/** The open example: who it is about and how it ended, over the conversation. */
function ExampleConversation({ example, agentName }: { example?: SecurityStoryFixExample; agentName: string }) {
  return (
    <div className="flex min-w-0 flex-col gap-[var(--spacing-system-lf)]">
      <div className="flex items-start justify-between gap-[var(--spacing-system-mf)]">
        <div className="flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-xxs)]">
          <P size="h3" loading={!example}>
            {example && companyLine(example)}
          </P>
          <P tone="secondary" loading={!example}>
            {example && headLine(example)}
          </P>
        </div>
        {example ? <ResultTag result={example.result} /> : <StatusBadge text="" loading className="w-24" />}
      </div>
      <DemoConversation
        conversation={example?.conversation ?? NO_CONVERSATION}
        agent={{ slug: SECURITY_STORY_AGENT, name: agentName }}
        asker={example ? { name: example.askedBy } : null}
        names
      />
    </div>
  );
}

/**
 * The examples of "How Mingo fixes it": the list, and beside it (under it in a narrow column) the open one's
 * conversation. Every conversation stands in ONE grid cell, as tall as the tallest, so opening another moves nothing.
 */
export function SecurityStoryFixExamples({ examples }: { examples: readonly SecurityStoryFixExample[] }) {
  const loading = useLoadingScope();
  const panelId = useId();
  const [openId, setOpenId] = useState<string | null>(null);
  const agentName = useAgentIdentityName(SECURITY_STORY_AGENT) ?? '';
  const open = examples.find(example => example.id === openId) ?? examples[0];
  const count = loading ? FIX_EXAMPLES_SKELETON_COUNT : examples.length;
  if (!loading && !open) return null;
  return (
    <div className="flex min-w-0 flex-col gap-[var(--spacing-system-xlf)] content-lg:flex-row content-lg:items-start">
      <div className="flex min-w-0 shrink-0 flex-col gap-[var(--spacing-system-mf)] content-lg:sticky content-lg:top-24 content-lg:w-[340px]">
        <Span size="h5" tone="secondary">
          {count} {count === 1 ? 'example' : 'examples'}
        </Span>
        <VerticalTabList
          label="Examples"
          panelId={panelId}
          tabs={examples.map(example => ({ id: example.id, label: companyLine(example) }))}
          activeTab={open?.id ?? ''}
          onTabChange={setOpenId}
          loading={loading}
          skeletonCount={FIX_EXAMPLES_SKELETON_COUNT}
          renderRow={tab => <ExampleRow example={tab && examples.find(example => example.id === tab.id)} />}
        />
        <P tone="secondary">{FIX_EXAMPLES_DISCLAIMER}</P>
      </div>
      <div
        id={panelId}
        role="tabpanel"
        aria-labelledby={open && verticalTabId(panelId, open.id)}
        tabIndex={0}
        className="grid min-w-0 flex-1 rounded-lg border border-ods-border bg-ods-card p-[var(--spacing-system-mf)] content-md:p-[var(--spacing-system-lf)]"
      >
        {loading ? (
          <ExampleConversation agentName={agentName} />
        ) : (
          examples.map(example => (
            <div
              key={example.id}
              data-testid="fix-example"
              // Out of sight, out of reach and unread, but still holding its height.
              inert={example.id !== open?.id}
              className={cn('min-w-0 [grid-area:1/1]', example.id !== open?.id && 'invisible')}
            >
              <ExampleConversation example={example} agentName={agentName} />
            </div>
          ))
        )}
      </div>
    </div>
  );
}
