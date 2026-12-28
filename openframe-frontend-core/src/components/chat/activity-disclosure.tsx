'use client';

import type { ReactNode } from 'react';

import { cn } from '../../utils/cn';
import { Chevron02RightIcon } from '../icons-v2-generated';
import { Button } from '../ui/button';
import { useCollapsible } from './hooks/use-collapsible';

interface ActivityDisclosureProps {
  /** The row's mark and words. */
  line: ReactNode;
  expanded: boolean;
  onToggle: () => void;
  /** What the line opens onto, under its mark on a hairline. None: a line of text, with nothing to press. */
  children?: ReactNode;
}

/** The shape every line of work shares (a call, a thought, a playbook step): text with a chevron that opens in place. */
export function ActivityDisclosure({ line, expanded, onToggle, children }: ActivityDisclosureProps) {
  const { innerRef, containerStyle } = useCollapsible({ expanded });
  const opens = children !== undefined && children !== null && children !== false;
  if (!opens) {
    return (
      <div className="flex w-full min-w-0 items-start gap-[var(--spacing-system-xs)] py-[var(--spacing-system-xxs)] text-ods-text-secondary text-h6">
        {line}
      </div>
    );
  }
  return (
    <>
      <Button variant="row" data-tone="inline" type="button" aria-expanded={expanded} onClick={onToggle}>
        {line}
        <span className="flex h-[1lh] shrink-0 items-center">
          <Chevron02RightIcon
            size={16}
            className={cn('transition-transform duration-200 motion-reduce:transition-none', expanded && 'rotate-90')}
          />
        </span>
      </Button>
      {/* Closed, its content is out of the tab order and not read out. */}
      <div style={containerStyle} inert={!expanded}>
        <div ref={innerRef}>
          <div className="ml-[var(--spacing-system-xsf)] grid min-w-0 grid-cols-1 gap-[var(--spacing-system-xxs)] border-l border-ods-border pb-[var(--spacing-system-xxs)] pl-[var(--spacing-system-sf)]">
            {children}
          </div>
        </div>
      </div>
    </>
  );
}
