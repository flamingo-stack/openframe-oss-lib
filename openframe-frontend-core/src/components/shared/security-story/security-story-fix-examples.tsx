'use client';

import { useId, useState } from 'react';

import type { DemoConversationPerson } from '../../../types/demo-conversation';
import type { SecurityStoryFixExample } from '../../../types/security-story';
import { FIX_EXAMPLE_RESULTS, FIX_EXAMPLES_DISCLAIMER, SECURITY_STORY_AGENT } from '../../../utils/security-story-copy';
import { DemoChatWindow } from '../../chat/demo-chat-window';
import { DemoConversation } from '../../chat/demo-conversation';
import { TextLinesByBreakpointSkeleton, TextLineSkeleton } from '../../loading/unified-skeleton';
import { useLoadingScope } from '../../ui/loading-scope';
import { SquareAvatar } from '../../ui/square-avatar';
import { StatusBadge } from '../../ui/status-badge';
import { P, Span } from '../../ui/typography';
import { VerticalTabList, verticalTabId } from '../../ui/vertical-tab-list';

/** The examples drawn while they are read: one per way it can end. */
export const FIX_EXAMPLES_SKELETON_COUNT = Object.keys(FIX_EXAMPLE_RESULTS).length;

const companyLine = ({ company, size }: Pick<SecurityStoryFixExample, 'company' | 'size'>): string =>
  [company, size].filter(Boolean).join(', ');

/** A role inside a sentence: "office manager", "IT lead" (letters that stand for words keep their case). */
const roleInSentence = (role: string): string =>
  /^[A-Z][a-z]/.test(role) ? role.charAt(0).toLowerCase() + role.slice(1) : role;

/** "Nora Quill, office manager" */
const personInSentence = ({ name, role }: DemoConversationPerson): string =>
  role ? `${name}, ${roleInSentence(role)}` : name;

/** "6 minutes. Asked by Nora Quill, office manager. Approved by Theo Marsh, IT lead." */
function headLine({ minutes, askedBy, approvedBy }: SecurityStoryFixExample): string {
  const people = `Asked by ${personInSentence(askedBy)}.${approvedBy ? ` Approved by ${personInSentence(approvedBy)}.` : ''}`;
  return minutes ? `${minutes} ${minutes === 1 ? 'minute' : 'minutes'}. ${people}` : people;
}

/** The face of whoever asks, in the list and in the window's header. */
function AskerFace({ person, sizePx }: { person?: DemoConversationPerson; sizePx: number }) {
  return (
    <SquareAvatar
      variant="round"
      sizePx={sizePx}
      src={person?.avatarUrl ?? undefined}
      alt={person?.name}
      fallback={person?.name}
      loading={!person}
      className="shrink-0"
    />
  );
}

function ResultTag({ result }: Pick<SecurityStoryFixExample, 'result'>) {
  const { label, colorScheme } = FIX_EXAMPLE_RESULTS[result];
  return <StatusBadge text={label} colorScheme={colorScheme} className="shrink-0" />;
}

/** The lines a request usually takes in the list: it wraps where the list is the narrow column beside the conversation. */
const REQUEST_LINES = { phone: 2, md: 1, lg: 2 } as const;

/** One example in the list: who asks, the kind of company, what it asked, how it ended and how long it took. */
function ExampleRow({ example }: { example?: SecurityStoryFixExample }) {
  return (
    <span className="flex min-w-0 items-start gap-[var(--spacing-system-sf)]">
      <AskerFace person={example?.askedBy} sizePx={32} />
      {example ? (
        <span className="flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-xsf)]">
          <Span tone="inherit">{companyLine(example)}</Span>
          <Span tone="inherit" size="h4">
            &ldquo;{example.conversation.request}&rdquo;
          </Span>
          <span className="flex items-center gap-[var(--spacing-system-xsf)]">
            <ResultTag result={example.result} />
            {example.minutes !== null && <Span tone="secondary">{example.minutes} min</Span>}
          </span>
        </span>
      ) : (
        <span className="flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-xsf)]">
          <TextLineSkeleton type="h6" as="span" className="w-3/4" />
          <TextLinesByBreakpointSkeleton type="h4" as="span" lines={REQUEST_LINES} />
          <StatusBadge text="" loading className="w-24" />
        </span>
      )}
    </span>
  );
}

/** The chat's one height, whichever example plays and while it is read: it scrolls inside, so nothing under it moves. */
const CHAT_HEIGHT_CLASS = 'h-[520px] content-md:h-[600px]';

/** Who the open example is about, over its chat: the kind of company, how long it took, who asked, how it ended. */
function ExampleHead({ example }: { example?: SecurityStoryFixExample }) {
  return (
    <div className="flex items-start justify-between gap-[var(--spacing-system-mf)]">
      <div className="flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-xxs)]">
        <P size="h3" loading={!example}>
          {example && companyLine(example)}
        </P>
        {/* On a phone the line takes two, or one when nobody was asked: always two, so another example moves nothing. */}
        <P tone="secondary" loading={!example} className="min-h-[2lh] content-md:min-h-0">
          {example && headLine(example)}
        </P>
      </div>
      {/* On a phone the list right above says it, and the kind of company needs the whole line. */}
      <span className="hidden shrink-0 content-md:block">
        {example ? <ResultTag result={example.result} /> : <StatusBadge text="" loading className="w-24" />}
      </span>
    </div>
  );
}

/**
 * The examples of "How Mingo fixes it": the list, and beside it (under it in a narrow column) the open one, played as a
 * live chat. They play one after another until a visitor picks one: that one plays to its end and stays, to be read.
 */
export function SecurityStoryFixExamples({ examples }: { examples: readonly SecurityStoryFixExample[] }) {
  const loading = useLoadingScope();
  const panelId = useId();
  const [openIndex, setOpenIndex] = useState(0);
  const [picked, setPicked] = useState(false);
  const open = examples[openIndex] ?? examples[0];
  const count = loading ? FIX_EXAMPLES_SKELETON_COUNT : examples.length;
  if (!loading && !open) return null;
  const pick = (id: string) => {
    setPicked(true);
    setOpenIndex(examples.findIndex(example => example.id === id));
  };
  // One example alone plays again by itself.
  const playNext = examples.length > 1 ? () => setOpenIndex((openIndex + 1) % examples.length) : undefined;
  return (
    <div className="flex min-w-0 flex-col gap-[var(--spacing-system-xlf)] content-lg:flex-row content-lg:items-start">
      <div className="flex min-w-0 shrink-0 flex-col gap-[var(--spacing-system-mf)] content-lg:sticky content-lg:top-24 content-lg:w-[360px]">
        <Span size="h5" tone="secondary">
          {count} {count === 1 ? 'example' : 'examples'}
        </Span>
        <VerticalTabList
          label="Examples"
          panelId={panelId}
          tabs={examples.map(example => ({ id: example.id, label: companyLine(example) }))}
          activeTab={open?.id ?? ''}
          onTabChange={pick}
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
        className="flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-mf)]"
      >
        <ExampleHead example={open} />
        <DemoChatWindow
          agent={SECURITY_STORY_AGENT}
          className={CHAT_HEIGHT_CLASS}
          aside={
            open && (
              <span className="flex min-w-0 items-center gap-[var(--spacing-system-xsf)]">
                <AskerFace person={open.askedBy} sizePx={24} />
                <Span className="truncate">{open.askedBy.name}</Span>
              </span>
            )
          }
        >
          <DemoConversation
            agent={SECURITY_STORY_AGENT}
            conversation={open?.conversation}
            asker={open?.askedBy}
            onFinished={picked ? null : playNext}
          />
        </DemoChatWindow>
      </div>
    </div>
  );
}
