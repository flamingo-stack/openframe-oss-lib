'use client';

import { Loader2 } from 'lucide-react';

import { cn } from '../../utils/cn';
import { Chevron02DownIcon } from '../icons-v2-generated/arrows/chevron-02-down-icon';
import { Button } from './button';

interface AutocompleteToggleProps {
  isOpen: boolean;
  isInvalid: boolean;
  /** The options are being read: the spinner takes the arrow's place. */
  loading: boolean;
  disabled: boolean;
  /** `false` draws no arrow and no button, only the spinner while loading. */
  showChevron: boolean;
  onClose: () => void;
}

/**
 * The right edge of an `Autocomplete` field at its full height, so a click beside the arrow counts too: it opens the
 * list and closes it, while the rest of the field only opens it. Out of the tab order: from the keyboard the field
 * opens with the arrow keys and closes with Escape.
 */
export function AutocompleteToggle({
  isOpen,
  isInvalid,
  loading,
  disabled,
  showChevron,
  onClose,
}: AutocompleteToggleProps) {
  const icon = loading ? (
    <Loader2
      className={cn(
        'size-4 animate-spin md:size-6',
        isInvalid ? 'text-ods-error' : isOpen ? 'text-ods-accent' : 'text-ods-text-secondary',
      )}
    />
  ) : (
    <Chevron02DownIcon
      className={cn(
        'size-4 transition-all duration-200 md:size-6',
        'text-ods-text-secondary',
        isOpen && 'rotate-180',
        isOpen && !isInvalid && 'text-ods-accent',
        isInvalid && 'text-ods-error',
      )}
    />
  );
  if (!showChevron) return loading ? icon : null;

  return (
    <Button
      variant="bare"
      size="wrap"
      type="button"
      tabIndex={-1}
      disabled={disabled}
      aria-label={isOpen ? 'Hide options' : 'Show options'}
      // Not faded when disabled: a disabled field greys its icons itself.
      className="self-stretch pr-3 disabled:opacity-100 [&_svg]:size-4 md:[&_svg]:size-6"
      // The caret stays in the field: focus leaving it and coming back would open the list again.
      onMouseDown={e => e.preventDefault()}
      onClick={e => {
        // Closed, the click is the field's own: it takes the focus and opens the list.
        if (!isOpen) return;
        e.stopPropagation();
        onClose();
      }}
    >
      {icon}
    </Button>
  );
}
