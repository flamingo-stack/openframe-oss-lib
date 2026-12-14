'use client';

import { useEffect, useId, useState } from 'react';
import type { ChatAppliedRule } from '../../chat-protocol/chat-message';
import { BrainIcon } from '../icons-v2-generated';
import { Button } from '../ui/button';
import { useChatHostExtensions } from './chat-host-extensions';
import { ExpandChevron } from './expand-chevron';

export interface AppliedRulesNoteProps {
  /** The answer's message id: what the host reads a live answer's rules by. */
  messageId: string;
  /** The authorized snapshots from the live chunk or the history. */
  rules?: ChatAppliedRule[];
}

/**
 * The saved rules (Mingo Memory) an answer followed, under what it said: one quiet line, "Followed 2 saved rules", that
 * opens the rules' text and layer. A live answer names its message only, and its rules come from the host
 * (`ChatHostExtensions.appliedRules.load`); with no rules, or none to read, it draws nothing.
 */
export function AppliedRulesNote({ messageId, rules }: AppliedRulesNoteProps) {
  const { appliedRules: host } = useChatHostExtensions();
  const [loaded, setLoaded] = useState<{ messageId: string; rules: ChatAppliedRule[] } | null>(null);
  const [expanded, setExpanded] = useState(false);
  const listId = useId();
  const load = rules ? undefined : host?.load;

  useEffect(() => {
    if (!load) return undefined;
    let current = true;
    load(messageId).then(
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

  const shown = rules ?? (loaded?.messageId === messageId ? loaded.rules : []);
  if (shown.length === 0) return null;

  return (
    <div className="flex flex-col gap-[var(--spacing-system-xxs)]" data-testid="chat-applied-rules">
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
        <span>
          Followed {shown.length} saved {shown.length === 1 ? 'rule' : 'rules'}
        </span>
        <ExpandChevron expanded={expanded} />
      </Button>
      {expanded && (
        <ul id={listId} className="flex flex-col gap-[var(--spacing-system-xs)] pl-[var(--spacing-system-mf)]">
          {shown.map(rule => (
            <li key={`${rule.id}:${rule.revisionId}`} className="flex flex-col">
              {host?.onOpen ? (
                <Button
                  variant="link"
                  size="compact"
                  noPaddingX
                  data-tone="primary"
                  type="button"
                  onClick={() => host.onOpen?.(rule)}
                  // A link the width of its words, read from the start: stretched by the column, a short rule centred.
                  className="h-auto justify-start self-start whitespace-normal text-left text-h6"
                >
                  {rule.text}
                </Button>
              ) : (
                <span className="text-ods-text-primary text-h6">{rule.text}</span>
              )}
              <span className="text-ods-text-secondary text-h6">{host?.scopeLabel?.(rule) ?? rule.scope.kind}</span>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
