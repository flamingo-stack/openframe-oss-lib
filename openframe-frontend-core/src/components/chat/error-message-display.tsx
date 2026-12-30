'use client';

import { forwardRef, useState } from 'react';
import { cn } from '../../utils/cn';
import { AlertCircleIcon } from '../icons-v2-generated';
import { Button } from '../ui/button';
import { ExpandChevron } from './expand-chevron';
import { useCollapsible } from './hooks/use-collapsible';
import type { ErrorMessageDisplayProps } from './types';

const iconTint = {
  error: 'text-ods-error',
  warning: 'text-ods-warning',
  info: 'text-ods-text-secondary',
} as const;

const ErrorMessageDisplay = forwardRef<HTMLDivElement, ErrorMessageDisplayProps>(
  ({ className, title, details, type = 'error', ...props }, ref) => {
    const [expanded, setExpanded] = useState(false);
    const { innerRef, containerStyle } = useCollapsible({ expanded });
    const hasDetails = Boolean(details);

    return (
      <div
        ref={ref}
        className={cn(
          // Figma `chat-info-block`: outlined on the page surface; the row spacing comes from the thread.
          'rounded-md border border-ods-border bg-ods-bg p-[var(--spacing-system-xs)]',
          className,
        )}
        {...props}
      >
        <Button
          variant="row"
          type="button"
          onClick={hasDetails ? () => setExpanded(prev => !prev) : undefined}
          aria-expanded={hasDetails ? expanded : undefined}
          aria-label={hasDetails ? (expanded ? 'Collapse details' : 'Expand details') : undefined}
          disabled={!hasDetails}
        >
          <AlertCircleIcon size={16} className={cn('shrink-0', iconTint[type])} />
          <span className={cn('min-w-0 flex-1 text-ods-text-primary text-h5', !expanded && 'truncate')}>{title}</span>
          {hasDetails && <ExpandChevron expanded={expanded} />}
        </Button>

        {hasDetails && (
          <div style={containerStyle}>
            <div ref={innerRef} className="px-[var(--spacing-system-lf)] pt-[var(--spacing-system-xs)]">
              <p className="text-ods-text-primary text-h6">{details}</p>
            </div>
          </div>
        )}
      </div>
    );
  },
);

ErrorMessageDisplay.displayName = 'ErrorMessageDisplay';

export { ErrorMessageDisplay };
