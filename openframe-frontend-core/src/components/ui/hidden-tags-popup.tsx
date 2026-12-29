'use client';

import { type CSSProperties, type ForwardedRef, type ReactNode, forwardRef } from 'react';
import { cn } from '../../utils/cn';
import { XmarkCircleIcon } from '../icons-v2-generated/signs-and-symbols/xmark-circle-icon';
import { Button } from './button';
import { EscapeLayer } from './escape-layer';

export interface HiddenTagItem {
  label: ReactNode;
  value: unknown;
}

export interface HiddenTagsPopupProps {
  items: HiddenTagItem[];
  onRemove?: (value: unknown) => void;
  /**
   * Closes the list on Escape. Given it, the list takes the key before the dialog it is in, wherever the focus is;
   * without it the list has no rule for Escape and the dialog closes.
   */
  onEscape?: () => void;
  disabled?: boolean;
  className?: string;
  style?: CSSProperties;
}

export const HiddenTagsPopup = forwardRef(function HiddenTagsPopupImpl(
  { items, onRemove, onEscape, disabled, className, style }: HiddenTagsPopupProps,
  ref: ForwardedRef<HTMLDivElement>,
) {
  const list = (
    <div
      ref={ref}
      style={style}
      className={cn(
        // Base positioning is neutral (left-anchored); consumers override via
        // `leftUnderBadge` (search-input, tag-search-input) or `className` (autocomplete).
        // Never wider than the field: a long name truncates, its remove button stays in view.
        'absolute left-0 top-full z-50 mt-1 min-w-[200px] max-w-full',
        'rounded-[6px] border border-ods-border bg-ods-card shadow-lg',
        'duration-150 animate-in fade-in-0 zoom-in-95',
        className,
      )}
    >
      {items.map(item => (
        <div
          key={String(item.value)}
          className={cn(
            'flex h-11 items-center justify-between gap-3 px-3 md:h-12',
            'border-b border-ods-border last:border-b-0',
          )}
        >
          <span
            className="min-w-0 flex-1 truncate uppercase text-ods-text-primary text-h5"
            title={typeof item.label === 'string' ? item.label : undefined}
          >
            {item.label}
          </span>
          {!disabled && onRemove && (
            <Button
              variant="bare"
              size="icon-sm"
              type="button"
              onClick={e => {
                e.stopPropagation();
                onRemove(item.value);
              }}
              className="shrink-0"
              aria-label={`Remove ${String(item.label)}`}
            >
              <XmarkCircleIcon className="text-ods-text-secondary" />
            </Button>
          )}
        </div>
      ))}
    </div>
  );
  return onEscape ? <EscapeLayer onEscape={onEscape}>{list}</EscapeLayer> : list;
});
HiddenTagsPopup.displayName = 'HiddenTagsPopup';
