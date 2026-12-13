'use client';

/**
 * The records a command takes, offered over the composer while one is typed after it (`/release-email v1.9`). The same
 * frame and rows as the `/` menu it follows. Nothing is picked until the person highlights or clicks one: Enter on what
 * is typed sends it as it is, and the server says whether it names a record.
 */

import type { ChatPlaybookOption } from '../../chat-protocol/playbook';
import { extractRecordLinks } from '../../chat-protocol/record-link';
import { cn } from '../../utils/cn';
import { Button } from '../ui/button';

export interface PlaybookRecordSuggestionsProps {
  /** The command's kind of record, in words ("release"): the list's name. */
  recordType: string;
  records: readonly ChatPlaybookOption[];
  /** -1: none yet. */
  highlightedIdx: number;
  onHover: (idx: number) => void;
  onSelect: (record: ChatPlaybookOption) => void;
}

/** What is put after the command, under the record's name, when it says more than the name does. */
function typedAs({ value, label }: ChatPlaybookOption): string | null {
  return value === label || extractRecordLinks(value).length > 0 ? null : value;
}

export function PlaybookRecordSuggestions({
  recordType,
  records,
  highlightedIdx,
  onHover,
  onSelect,
}: PlaybookRecordSuggestionsProps) {
  if (records.length === 0) return null;
  return (
    <div
      role="menu"
      aria-label={`Choose a ${recordType}`}
      className="absolute bottom-full left-0 right-0 z-50 mb-2 max-h-96 overflow-y-auto overscroll-contain rounded-md border border-ods-border bg-ods-card shadow-lg"
    >
      {records.map((record, index) => {
        const typed = typedAs(record);
        return (
          <Button
            key={record.value}
            variant="row"
            type="button"
            role="menuitem"
            tabIndex={-1}
            aria-current={index === highlightedIdx ? 'true' : undefined}
            onMouseEnter={() => onHover(index)}
            // The editor keeps its focus and caret while a row is clicked.
            onMouseDown={event => event.preventDefault()}
            onClick={() => onSelect(record)}
            className={cn(index === highlightedIdx && 'bg-ods-bg-hover')}
          >
            <span className="flex min-w-0 flex-1 flex-col">
              <span className="truncate text-ods-text-primary text-h4">{record.label}</span>
              {typed && <span className="truncate text-ods-text-secondary text-h6">{typed}</span>}
            </span>
          </Button>
        );
      })}
    </div>
  );
}
