'use client';

import { useId, useState } from 'react';

import type { SecurityStoryFixExample } from '../../../types/security-story';
import {
  FIX_EXAMPLE_RESULTS,
  FIX_EXAMPLES_DISCLAIMER,
  fixExampleCompanyLine,
  SECURITY_STORY_AGENT,
} from '../../../utils/security-story-copy';
import { DemoChatWindow } from '../../chat/demo-chat-window';
import { DemoConversation } from '../../chat/demo-conversation';
import { DemoPerson } from '../../chat/demo-person';
import { useLoadingScope } from '../../ui/loading-scope';
import { P, Span } from '../../ui/typography';
import { VerticalTabList, verticalTabId } from '../../ui/vertical-tab-list';
import { SecurityStoryFixExampleHead } from './security-story-fix-example-head';
import { SecurityStoryFixExampleRow } from './security-story-fix-example-row';

/** The examples drawn while they are read: one per way it can end. */
export const FIX_EXAMPLES_SKELETON_COUNT = Object.keys(FIX_EXAMPLE_RESULTS).length;

/** The chat's one height, whichever example plays and while it is read: it scrolls inside, so nothing under it moves. */
const CHAT_HEIGHT_CLASS = 'h-[520px] content-md:h-[600px]';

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
      <div className="flex min-w-0 shrink-0 flex-col gap-[var(--spacing-system-mf)] content-lg:w-[360px]">
        <Span size="h5" tone="secondary">
          {count} {count === 1 ? 'example' : 'examples'}
        </Span>
        <VerticalTabList
          label="Examples"
          panelId={panelId}
          tabs={examples.map(example => ({ id: example.id, label: fixExampleCompanyLine(example) }))}
          activeTab={open?.id ?? ''}
          onTabChange={pick}
          loading={loading}
          rows={{
            skeletonCount: FIX_EXAMPLES_SKELETON_COUNT,
            render: tab => (
              <SecurityStoryFixExampleRow example={tab && examples.find(example => example.id === tab.id)} />
            ),
          }}
        />
        <P tone="secondary">{FIX_EXAMPLES_DISCLAIMER}</P>
      </div>
      <div
        id={panelId}
        role="tabpanel"
        aria-labelledby={open && verticalTabId(panelId, open.id)}
        className="flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-mf)]"
      >
        <SecurityStoryFixExampleHead example={open} />
        <DemoChatWindow
          agent={SECURITY_STORY_AGENT}
          className={CHAT_HEIGHT_CLASS}
          aside={open && <DemoPerson person={open.askedBy} agent={SECURITY_STORY_AGENT} />}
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
