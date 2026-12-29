'use client';

import { type ReactNode, useEffect, useId, useState } from 'react';
import type { ChatAppliedRule, ChatAppliedRulesPart } from '../../chat-protocol/applied-rules';
import { BrainIcon } from '../icons-v2-generated';
import { Button } from '../ui/button';
import { useChatHostExtensions } from './chat-host-extensions';
import { ExpandChevron } from './expand-chevron';

export type AppliedRulesNoteProps = Pick<ChatAppliedRulesPart['data'], 'messageId' | 'rules' | 'sessionNotes'>;

export function AppliedRulesNote({ messageId, rules, sessionNotes }: AppliedRulesNoteProps) {
  const { appliedRules: host } = useChatHostExtensions();
  const [loaded, setLoaded] = useState<{ messageId: string; rules: ChatAppliedRule[] } | null>(null);
  const [expanded, setExpanded] = useState(false);
  const listId = useId();
  const hasSnapshots = rules !== undefined || sessionNotes !== undefined;
  const load = hasSnapshots ? undefined : host?.load;

  useEffect(() => {
    if (!load) return undefined;
    let current = true;
    void load(messageId).then(
      found => {
        if (current) setLoaded({ messageId, rules: found });
      },
      // A rule that cannot be read is a line that is not drawn: the answer itself is whole.
      () => {},
    );
    return () => {
      current = false;
    };
  }, [load, messageId]);

  const loadedRules = loaded?.messageId === messageId ? loaded.rules : [];
  const shownRules = hasSnapshots ? (rules ?? []) : loadedRules;
  const shownNotes = sessionNotes ?? [];
  if (shownRules.length === 0 && shownNotes.length === 0) return null;

  return (
    <div className="grid gap-[var(--spacing-system-xxs)]" data-testid="chat-applied-rules">
      <Button
        variant="link"
        size="compact"
        noPaddingX
        type="button"
        onClick={() => setExpanded(open => !open)}
        aria-expanded={expanded}
        aria-controls={listId}
        className="w-fit gap-[var(--spacing-system-xxs)] text-h6"
      >
        <BrainIcon className="h-4 w-4 shrink-0" />
        <span>{memorySummary(shownRules.length, shownNotes.length)}</span>
        <ExpandChevron expanded={expanded} />
      </Button>
      {expanded && (
        <ul id={listId} className="grid gap-[var(--spacing-system-xs)] pl-[var(--spacing-system-mf)]">
          {shownRules.map(rule => (
            <MemoryUsageRow
              key={`${rule.id}:${rule.revisionId}`}
              scope={host?.scopeLabel?.(rule) ?? rule.scope.kind}
              actions={host?.renderRuleActions?.(rule)}
            >
              {host?.onOpen ? (
                <Button
                  variant="link"
                  size="compact"
                  noPaddingX
                  data-tone="primary"
                  type="button"
                  onClick={() => host.onOpen?.(rule)}
                  className="h-auto justify-start self-start whitespace-normal text-left text-h6"
                >
                  {rule.text}
                </Button>
              ) : (
                <span className="text-ods-text-primary text-h6">{rule.text}</span>
              )}
            </MemoryUsageRow>
          ))}
          {shownNotes.map(note => (
            <MemoryUsageRow
              key={`${note.id}:${note.revisionId}`}
              scope="This chat only · Note"
              actions={host?.renderSessionNoteActions?.(note)}
            >
              <span className="text-ods-text-primary text-h6">{note.text}</span>
            </MemoryUsageRow>
          ))}
        </ul>
      )}
    </div>
  );
}

function memorySummary(ruleCount: number, noteCount: number): string {
  if (noteCount > 0) return 'Memory used in this answer';
  return `Followed ${ruleCount} saved ${ruleCount === 1 ? 'rule' : 'rules'}`;
}

function MemoryUsageRow({ children, scope, actions }: { children: ReactNode; scope: ReactNode; actions: ReactNode }) {
  return (
    <li className="flex items-start gap-[var(--spacing-system-xs)]">
      <div className="grid min-w-0 flex-1">
        {children}
        <span className="text-ods-text-secondary text-h6">{scope}</span>
      </div>
      {actions}
    </li>
  );
}
