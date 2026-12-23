'use client';

import * as PopoverPrimitive from '@radix-ui/react-popover';
import * as ScrollAreaPrimitive from '@radix-ui/react-scroll-area';
import { Loader2 } from 'lucide-react';
import {
  type ChangeEvent,
  type ForwardedRef,
  type KeyboardEvent,
  type MouseEvent as ReactMouseEvent,
  type ReactElement,
  type ReactNode,
  forwardRef,
  useEffect,
  useImperativeHandle,
  useMemo,
  useRef,
  useState,
} from 'react';
import { MEASURE_LAYER_CLASS, useAutoLimitTags } from '../../hooks/ui/use-auto-limit-tags';
import { useViewportCollisionPadding } from '../../hooks/ui/use-viewport-collision-padding';
import { cn } from '../../utils/cn';
import { Chevron02DownIcon } from '../icons-v2-generated/arrows/chevron-02-down-icon';
import { TrashIcon } from '../icons-v2-generated/interface/trash-icon';
import { CheckIcon } from '../icons-v2-generated/signs-and-symbols/check-icon';
import { XmarkCircleIcon } from '../icons-v2-generated/signs-and-symbols/xmark-circle-icon';
import { LoadingRegion } from '../loading/loading-region';
import { TextLineSkeleton, UnifiedSkeleton } from '../loading/unified-skeleton';
import { Button } from './button';
import { FieldWrapper } from './field-wrapper';
import { HiddenTagsPopup } from './hidden-tags-popup';
import { LoadingItems, useLoadingScope } from './loading-scope';
import { useRememberedSelection, useSettledOptions } from './server-search-options';
import { Tag } from './tag';
import { TruncateText } from './truncate-text';

export interface AutocompleteOption<T = string> {
  label: string;
  value: T;
  /**
   * Leading glyph for this option — a flag, a crest, a logo, an avatar.
   *
   * Rendered by the DEFAULT option row and, for the selected option, in the
   * input's start adornment. Entity pickers (a state, a club, a city) read as
   * a list of names without it, so it belongs on the shared control rather
   * than in a `renderOption` each caller re-invents.
   */
  icon?: ReactNode;
  /**
   * Second, quieter line under the label — a club's home city, the states a
   * region covers, a person's email.
   *
   * A plain string is truncated with a tooltip; a node is rendered as-is, so an
   * option can carry richer detail (a row of state flags, say). The row grows
   * to fit either.
   */
  description?: ReactNode;
}

export type AutocompleteInputChangeReason = 'input' | 'reset' | 'clear';

interface AutocompleteBaseProps<T = string> {
  /** Available options to select from */
  options: AutocompleteOption<T>[];
  /** Placeholder text */
  placeholder?: string;
  /** Whether the component is disabled */
  disabled?: boolean;
  /**
   * Element displayed at the start of the input.
   *
   * OPTIONAL for an icon-bearing option list: when omitted, the SELECTED
   * option's own `icon` is used, so the trigger and the list agree without the
   * caller wiring it twice. Pass this to override (a static search glyph, say).
   */
  startAdornment?: ReactNode;
  /** Whether to show clear button */
  showClearAll?: boolean;
  /** Custom className for the container */
  className?: string;
  /** Custom className for the dropdown */
  dropdownClassName?: string;
  /** When true, allows creating new options by typing */
  freeSolo?: boolean;
  /** Label for the input */
  label?: string;
  /** Label scale forwarded to FieldWrapper ('large' = text-h4 for designs with body-scale field titles) */
  labelVariant?: 'default' | 'large';
  /** Error message displayed below the field */
  error?: string;
  /** Custom filter function */
  filterOptions?: (options: AutocompleteOption<T>[], inputValue: string) => AutocompleteOption<T>[];
  /** Render custom option content */
  renderOption?: (option: AutocompleteOption<T>, isSelected: boolean) => ReactNode;
  /** When true, shows validation error styling */
  invalid?: boolean;
  /** No options text */
  noOptionsText?: string;
  /** Controlled input value. When provided, the component won't manage input state internally. */
  inputValue?: string;
  /** Callback when input value changes (typing, selection, clearing). Fires in both controlled and uncontrolled modes. */
  onInputChange?: (value: string, reason: AutocompleteInputChangeReason) => void;
  /** Loading state */
  loading?: boolean;
  /** Loading text */
  loadingText?: string;
  /**
   * Option rows the list draws while `loading`: the options the host reads (its search's limit). Default a typical
   * count.
   */
  loadingRows?: number;
  /**
   * The field itself is read and has not arrived (its value and its options): it draws its skeleton, as in a
   * loading scope. DISTINCT from `loading`, a search in flight under a field that stays up.
   */
  fieldLoading?: boolean;
  /** When true, shows a clickable "+ Create" option when no results match the input */
  creatable?: boolean;
  /** Callback fired after a new option is created via creatable. Use it to persist the new option server-side, etc. */
  onCreateOption?: (inputValue: string) => void;
  /** Max length for a created option. When exceeded, creation is blocked and a hint is shown. Omit for no limit. */
  maxCreateLength?: number;
  /** When set, each unselected option shows a hover trash button that calls this. Omit to hide delete. */
  onDeleteOption?: (value: T) => void;
  isDeletingOption?: boolean;
  /** When true, disables built-in client-side filtering (useful when options are filtered server-side via onInputChange) */
  disableClientFilter?: boolean;
  /**
   * Server search. When set, `options` is the server's answer to the query
   * reported here, not a list to filter:
   *
   * - called with the raw query on every keystroke (debounce in the caller),
   *   and with `''` whenever the field resets — a pick, closing the dropdown,
   *   Escape, the clear button — so the caller can go back to its unfiltered
   *   first page. Repeats are not reported.
   * - nothing is filtered locally (`filterOptions` / `disableClientFilter` are
   *   moot).
   * - while `loading`, the options stay listed (the field's spinner still
   *   turns), and an `options` emptied mid-load falls back to the last list
   *   that settled; the loading rows show only with nothing to list yet.
   * - a selected value missing from the current answer keeps the label and
   *   icon of the last option seen for it (see also `selectedOptions`).
   */
  onSearchChange?: (query: string) => void;
  /**
   * Options for the current value(s) that `options` may not include — e.g. a
   * pre-selected value the server's first page never returned. Consulted only
   * to render the selection (field label, icon, tags) when `options` has no
   * match; never listed.
   */
  selectedOptions?: AutocompleteOption<T>[];
  /** Whether to show the chevron icon. Default true */
  showChevron?: boolean;
  /** Whether to clear the input when the dropdown opens (single mode only). Default true */
  clearOnOpen?: boolean;
}

export interface AutocompleteSingleProps<T = string> extends AutocompleteBaseProps<T> {
  /** Single-select mode (default) */
  multiple?: false;
  /** Currently selected value */
  value: T | null;
  /** Callback when selection changes */
  onChange: (value: T | null) => void;
}

export interface AutocompleteMultipleProps<T = string> extends AutocompleteBaseProps<T> {
  /** Enable multi-select mode */
  multiple: true;
  /** Currently selected values */
  value: T[];
  /** Callback when selection changes */
  onChange: (value: T[]) => void;
  /** Close the options after a pick. Multi-select keeps them open by default. */
  closeOnSelect?: boolean;
  /** Maximum number of items that can be selected */
  maxItems?: number;
  /** Render custom tag content */
  renderTag?: (option: AutocompleteOption<T>) => ReactNode;
  /** Maximum number of visible tags. Set to "auto" for automatic calculation based on available width. Default "auto" */
  limitTags?: number | 'auto';
  /** Custom render function for the "+N" overflow chip */
  getLimitTagsText?: (more: number) => ReactNode;
  /**
   * Show every tag in full, wrapping onto more lines: the field grows instead
   * of truncating labels and collapsing the rest into "+N". `limitTags` is
   * ignored. For short pickers whose picks must stay readable (ticket titles).
   */
  wrapTags?: boolean;
}

export type AutocompleteProps<T = string> = AutocompleteSingleProps<T> | AutocompleteMultipleProps<T>;

// Inner input styles matching Input component
const innerInputStyles = cn(
  'min-w-[60px] flex-1 border-none bg-transparent outline-none',
  'text-h4',
  'text-ods-text-primary placeholder:text-ods-text-secondary',
  // Disabled - match Input exactly (value greys out, placeholder dims further)
  'disabled:cursor-not-allowed disabled:text-ods-text-disabled disabled:placeholder:text-ods-border',
);

/** The field's height, read by the field and by its skeleton. */
const AUTOCOMPLETE_ANCHOR_HEIGHT_CLASS = 'min-h-11 md:min-h-12';
/** An option row's frame, read by the rows and by the list's loading state. */
const AUTOCOMPLETE_OPTION_ROW_CLASS =
  'flex min-h-11 items-center border-b border-ods-border px-[var(--spacing-system-mf)] py-[var(--spacing-system-xsf)] last:border-b-0 md:min-h-12 text-h4';
/**
 * Option rows the list's loading state draws when its host states no `loadingRows`: a typical count. A host that
 * reads its options with a limit (a server search) passes that limit.
 */
const AUTOCOMPLETE_LOADING_ROWS = 5;
const AUTOCOMPLETE_ANCHOR_SHAPE_CLASS = 'rounded-[6px]';

interface AutocompleteSkeletonProps {
  /** The field's label: the page's own words, drawn as they are. */
  label?: string;
  labelVariant?: 'default' | 'large';
  className?: string;
}

/** A field while its options are read: its label for real, its control a box of the control's height. */
function AutocompleteSkeleton({ label, labelVariant, className }: AutocompleteSkeletonProps) {
  return (
    <FieldWrapper label={label} labelVariant={labelVariant} className={className}>
      <UnifiedSkeleton className={cn('w-full', AUTOCOMPLETE_ANCHOR_SHAPE_CLASS, AUTOCOMPLETE_ANCHOR_HEIGHT_CLASS)} />
    </FieldWrapper>
  );
}

function AutocompleteInner<T = string>(props: AutocompleteProps<T>, ref: ForwardedRef<HTMLDivElement>) {
  // In a loading scope the field is its skeleton (drawn at the end, after every hook has run).
  const inScope = useLoadingScope();
  const {
    options,
    disabled = false,
    startAdornment,
    showClearAll = true,
    className,
    dropdownClassName,
    freeSolo = false,
    label,
    labelVariant,
    error,
    filterOptions,
    renderOption,
    invalid = false,
    noOptionsText = 'No options',
    inputValue: inputValueProp,
    onInputChange,
    loading = false,
    loadingText = 'Loading options',
    loadingRows = AUTOCOMPLETE_LOADING_ROWS,
    fieldLoading = false,
    creatable = false,
    onCreateOption,
    maxCreateLength,
    onDeleteOption,
    isDeletingOption = false,
    disableClientFilter = false,
    onSearchChange,
    selectedOptions: selectedOptionsProp,
    showChevron = true,
    clearOnOpen = true,
  } = props;
  const serverSearch = onSearchChange !== undefined;

  const multiple = props.multiple ?? false;
  const placeholder = props.placeholder ?? (multiple ? 'Add More...' : 'Select...');

  // Multiple-only props
  const maxItems = multiple ? (props as AutocompleteMultipleProps<T>).maxItems : undefined;
  const renderTag = multiple ? (props as AutocompleteMultipleProps<T>).renderTag : undefined;
  const wrapTags = multiple && ((props as AutocompleteMultipleProps<T>).wrapTags ?? false);
  const limitTagsProp = multiple ? ((props as AutocompleteMultipleProps<T>).limitTags ?? 'auto') : 'auto';
  const getLimitTagsText = multiple
    ? ((props as AutocompleteMultipleProps<T>).getLimitTagsText ?? ((more: number) => `+${more}`))
    : (more: number) => `+${more}`;

  // Normalize value to array for internal use. Memoised: the single-value and
  // empty branches both minted a new array on every render, so the memo keyed
  // on this never hit.
  const valueArray: T[] = useMemo(
    () => (multiple ? (props.value as T[]) : props.value != null ? [props.value as T] : []),
    [multiple, props.value],
  );

  const [internalInputValue, setInternalInputValue] = useState('');
  const isInputControlled = inputValueProp !== undefined;
  const inputValue = isInputControlled ? inputValueProp : internalInputValue;

  // The last query handed to `onSearchChange`: every close resets the field,
  // and a reset of a field that was never searched is not news to the caller.
  // Read and written from event handlers only.
  const reportedQueryRef = useRef('');
  const reportQuery = (value: string, reason: AutocompleteInputChangeReason) => {
    if (!onSearchChange) return;
    // A reset or clear is never a query, even when it refills the field with
    // the selected label (`clearOnOpen={false}`).
    const query = reason === 'input' ? value : '';
    if (query === reportedQueryRef.current) return;
    reportedQueryRef.current = query;
    onSearchChange(query);
  };

  const updateInputValue = (value: string, reason: AutocompleteInputChangeReason) => {
    if (!isInputControlled) {
      setInternalInputValue(value);
    }
    onInputChange?.(value, reason);
    reportQuery(value, reason);
  };

  const [isOpen, setIsOpen] = useState(false);
  const [highlightedIndex, setHighlightedIndex] = useState(-1);
  const viewportPadding = useViewportCollisionPadding();
  const containerRef = useRef<HTMLDivElement>(null);
  const hiddenTagsPopupRef = useRef<HTMLDivElement>(null);

  const isInvalid = invalid || !!error;

  // Combine refs
  useImperativeHandle(ref, () => containerRef.current as HTMLDivElement);

  // Server search: what to list (steady between keystrokes) and the last
  // option seen per selected value. Both pass through untouched otherwise.
  const listedOptions = useSettledOptions(options, loading, serverSearch);
  const rememberedSelection = useRememberedSelection(listedOptions, valueArray, serverSearch);

  // Get selected options
  const selectedOptions = useMemo(() => {
    return valueArray.map(
      v =>
        listedOptions.find(opt => opt.value === v) ??
        selectedOptionsProp?.find(opt => opt.value === v) ??
        rememberedSelection.get(v) ?? { label: String(v), value: v },
    );
  }, [valueArray, listedOptions, selectedOptionsProp, rememberedSelection]);

  // Single mode: the currently selected option
  const selectedOption = !multiple && selectedOptions.length > 0 ? selectedOptions[0] : null;
  // A single-select trigger shows the selection's glyph unless the caller
  // supplied its own adornment.
  const resolvedStartAdornment = startAdornment ?? selectedOption?.icon ?? null;

  // Placeholder logic
  const inputPlaceholder = multiple ? (valueArray.length === 0 ? placeholder : 'Add More...') : placeholder;

  // ---- Auto limit tags via shared hook ----
  // Destructured rather than kept as `autoLimitTags.<x>Ref`: reaching through
  // the object in JSX reads the property on every render, which is a ref
  // access in render even though the ref object itself is only being handed to
  // React. Pulling them out once is what the other consumers of this hook do.
  const {
    visibleCount: autoVisibleCount,
    middleRef,
    measureRef,
    textMeasureRef,
    badgeRef,
    inputRef,
  } = useAutoLimitTags({
    count: multiple ? selectedOptions.length : 0,
    limitTags: multiple ? (wrapTags ? selectedOptions.length : limitTagsProp) : 0,
    placeholder: inputPlaceholder,
  });

  const visibleCount = multiple ? autoVisibleCount : 0;
  const visibleTags = multiple ? selectedOptions.slice(0, visibleCount) : [];
  const hiddenTags = multiple ? selectedOptions.slice(visibleCount) : [];
  const hiddenTagsCount = multiple ? selectedOptions.length - visibleCount : 0;

  const [showHiddenTags, setShowHiddenTags] = useState(false);
  const hiddenTagsRef = useRef<HTMLDivElement>(null);

  // Close hidden tags list on outside click
  useEffect(() => {
    if (!showHiddenTags) return undefined;
    const handleClick = (e: MouseEvent) => {
      const target = e.target as Node;
      const inButton = hiddenTagsRef.current?.contains(target);
      const inPopup = hiddenTagsPopupRef.current?.contains(target);
      if (!inButton && !inPopup) {
        setShowHiddenTags(false);
      }
    };
    document.addEventListener('mousedown', handleClick);
    return () => document.removeEventListener('mousedown', handleClick);
  }, [showHiddenTags]);

  // Synchronously open dropdown, pre-filling input when clearOnOpen is false
  const openDropdown = () => {
    if (!multiple && !clearOnOpen && selectedOption) {
      updateInputValue(selectedOption.label, 'reset');
    }
    setShowHiddenTags(false);
    setIsOpen(true);
  };

  // Input display value:
  // - Single mode, closed, has selection → show selected label
  // - Single mode, open, clearOnOpen=false → show inputValue (pre-filled with label)
  // - Otherwise → show inputValue (what user is typing)
  const inputDisplayValue = !multiple && !isOpen && selectedOption ? selectedOption.label : inputValue;

  // Filter options based on inputValue
  const filteredOptions = useMemo(() => {
    // The server already filtered: its answer is the list.
    if (serverSearch) {
      return listedOptions;
    }

    if (disableClientFilter) {
      return options;
    }

    if (filterOptions) {
      return filterOptions(options, inputValue);
    }

    if (!inputValue.trim()) {
      return options;
    }

    const lowerInput = inputValue.toLowerCase();
    return options.filter(opt => opt.label.toLowerCase().includes(lowerInput));
  }, [options, listedOptions, serverSearch, inputValue, filterOptions, disableClientFilter]);

  // The list gives way to its loading rows while loading — except under server
  // search with something to show, where the rows stay until the answer lands.
  const showLoadingRows = loading && (!serverSearch || filteredOptions.length === 0);

  // Show "+ Create" option when creatable is on, user typed something, and nothing matched
  const showCreateOption = creatable && inputValue.trim().length > 0 && filteredOptions.length === 0;
  const isCreateTooLong = maxCreateLength != null && inputValue.trim().length > maxCreateLength;

  // Handle creating a new option
  const handleCreate = () => {
    const trimmed = inputValue.trim();
    if (!trimmed || (maxCreateLength != null && trimmed.length > maxCreateLength)) return;

    const newValue = trimmed as T;

    if (multiple) {
      if (maxItems && valueArray.length >= maxItems) return;
      (props as AutocompleteMultipleProps<T>).onChange([...valueArray, newValue]);
    } else {
      (props as AutocompleteSingleProps<T>).onChange(newValue);
    }

    updateInputValue('', 'reset');
    setIsOpen(false);
    onCreateOption?.(trimmed);
  };

  // Reset highlighted index when options change. Adjusted while rendering, not
  // from an effect: the highlight is drawn from this value in THIS render, so an
  // effect commits one frame highlighting whatever row now happens to sit at the
  // old index — and Enter pressed in that frame selects it.
  const [highlightedFor, setHighlightedFor] = useState(filteredOptions.length);
  if (highlightedFor !== filteredOptions.length) {
    setHighlightedFor(filteredOptions.length);
    setHighlightedIndex(-1);
  }

  // Handle input change
  const handleInputChange = (e: ChangeEvent<HTMLInputElement>) => {
    updateInputValue(e.target.value, 'input');
    if (!isOpen) {
      setIsOpen(true);
    }
    setHighlightedIndex(-1);
  };

  // Handle option selection
  const handleSelect = (option: AutocompleteOption<T>) => {
    if (multiple) {
      // Multiple mode: toggle selection
      const isSelected = valueArray.includes(option.value);

      if (isSelected) {
        (props as AutocompleteMultipleProps<T>).onChange(valueArray.filter(v => v !== option.value));
      } else {
        if (maxItems && valueArray.length >= maxItems) {
          return;
        }
        (props as AutocompleteMultipleProps<T>).onChange([...valueArray, option.value]);
      }

      updateInputValue('', 'reset');
      inputRef.current?.focus();
      if (props.multiple && props.closeOnSelect) {
        setIsOpen(false);
        setHighlightedIndex(-1);
      }
    } else {
      // Single mode: select and close
      (props as AutocompleteSingleProps<T>).onChange(option.value);
      // When clearOnOpen is false, keep the label as inputValue so
      // filteredOptions is pre-computed before the next open (prevents flicker)
      updateInputValue(clearOnOpen ? '' : option.label, 'reset');
      setIsOpen(false);
    }
  };

  // Handle clear
  const handleClearAll = (e: ReactMouseEvent) => {
    e.stopPropagation();
    e.preventDefault();
    if (multiple) {
      (props as AutocompleteMultipleProps<T>).onChange([]);
    } else {
      (props as AutocompleteSingleProps<T>).onChange(null);
    }
    if (!isInputControlled) {
      setInternalInputValue('');
    }
    onInputChange?.('', 'clear');
    reportQuery('', 'clear');
    setIsOpen(false);
  };

  // Handle keyboard navigation
  const handleKeyDown = (e: KeyboardEvent) => {
    switch (e.key) {
      case 'ArrowDown':
        e.preventDefault();
        if (!isOpen) {
          openDropdown();
        }
        setHighlightedIndex(prev => (prev < filteredOptions.length - 1 ? prev + 1 : 0));
        break;
      case 'ArrowUp':
        e.preventDefault();
        setHighlightedIndex(prev => (prev > 0 ? prev - 1 : filteredOptions.length - 1));
        break;
      case 'Enter':
        e.preventDefault();
        if (showCreateOption) {
          handleCreate();
        } else if (highlightedIndex >= 0 && filteredOptions[highlightedIndex]) {
          handleSelect(filteredOptions[highlightedIndex]);
        } else if (freeSolo && inputValue.trim()) {
          const newOption: AutocompleteOption<T> = {
            label: inputValue.trim(),
            value: inputValue.trim() as T,
          };
          handleSelect(newOption);
        }
        break;
      case 'Escape': {
        // Restore label when clearOnOpen is false, same as handleOpenChange close
        const resetValue = !multiple && !clearOnOpen && selectedOption ? selectedOption.label : '';
        updateInputValue(resetValue, 'reset');
        setIsOpen(false);
        setHighlightedIndex(-1);
        break;
      }
      case 'Backspace':
        break;
    }
  };

  // Handle popover open/close
  const handleOpenChange = (open: boolean) => {
    if (open) {
      openDropdown();
    } else {
      // When clearOnOpen is false and there's a selection, restore the label
      // so filteredOptions stays pre-computed for the next open
      const resetValue = !multiple && !clearOnOpen && selectedOption ? selectedOption.label : '';
      updateInputValue(resetValue, 'reset');
      setIsOpen(false);
    }
  };

  const canAddMore = multiple ? !maxItems || valueArray.length < maxItems : true;
  const hasValue = valueArray.length > 0;

  const trailingIcon = loading ? (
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

  const popover = (
    <PopoverPrimitive.Root open={isOpen} onOpenChange={handleOpenChange} modal={false}>
      <PopoverPrimitive.Anchor asChild>
        <div
          // Same marker Input/Textarea/Select expose — it is how a form finds
          // (and scrolls to) the first field that failed validation.
          data-invalid={isInvalid || undefined}
          className={cn(
            // Layout — single line, no wrapping
            'flex cursor-text items-center border',
            AUTOCOMPLETE_ANCHOR_SHAPE_CLASS,
            AUTOCOMPLETE_ANCHOR_HEIGHT_CLASS,
            'focus-within:outline-none',
            'transition-colors duration-200',
            'border-ods-border bg-ods-card',
            'group',
            !disabled &&
              'hover:border-ods-border-hover hover:bg-ods-bg-hover active:border-ods-border-active active:bg-ods-bg-active',
            disabled && '!cursor-not-allowed bg-ods-bg',
            // Adornments / chevron carry their own colour — grey them with the
            // value so a disabled field reads as one flat colour. Scoped to the
            // DIRECT span child (the start adornment) on purpose: as a descendant
            // rule it also hit the selected `Tag` chips in the middle zone, whose
            // label is a span, and they went invisible against their own fill in
            // the light theme. Anything nested inside the adornment that sets its
            // own colour keeps it; anything that doesn't inherits the grey.
            '[&>span]:has-[:disabled]:text-ods-text-disabled [&_svg]:has-[:disabled]:text-ods-text-disabled',
            isOpen && !isInvalid && 'border-ods-accent hover:border-ods-accent',
            isInvalid && 'border-ods-error hover:border-ods-error',
          )}
          onClick={() => {
            if (!disabled) {
              inputRef.current?.focus();
              openDropdown();
            }
          }}
        >
          {/* Start Adornment — the caller's, else the selected option's own icon. */}
          {resolvedStartAdornment && (
            <span
              className={cn(
                // Images are sized alongside svgs: an entity adornment is
                // usually a flag or a crest, and an unconstrained <img> lays
                // out at 0x0 inside this flex row.
                'flex-shrink-0 pl-3 text-ods-text-secondary transition-colors duration-200',
                '[&_img]:size-4 [&_img]:object-contain md:[&_img]:size-6 [&_svg]:size-4 md:[&_svg]:size-6',
                isOpen && !isInvalid && 'text-ods-accent',
                isInvalid && 'text-ods-error',
              )}
            >
              {resolvedStartAdornment}
            </span>
          )}

          {/* Middle zone: tags + input — single line with overflow, or wrapped lines with `wrapTags` */}
          <div
            ref={middleRef}
            className={cn(
              'flex min-w-0 flex-1 items-center gap-2 px-2',
              wrapTags ? 'flex-wrap py-[var(--spacing-system-xsf)]' : 'overflow-hidden',
            )}
          >
            {/* Tags (multiple mode only) */}
            {multiple &&
              visibleTags.map(option => (
                <Tag
                  key={String(option.value)}
                  variant="outline"
                  className={wrapTags ? 'max-w-full' : undefined}
                  labelClassName={wrapTags ? 'truncate' : 'max-w-[90px] truncate'}
                  label={renderTag ? renderTag(option) : option.label}
                  onClose={
                    !disabled
                      ? () => {
                          (props as AutocompleteMultipleProps<T>).onChange(valueArray.filter(v => v !== option.value));
                        }
                      : undefined
                  }
                />
              ))}

            {/* Overflow indicator button (multiple mode only) */}
            {multiple && hiddenTagsCount > 0 && (
              <div ref={hiddenTagsRef} className="shrink-0">
                <Button
                  variant="chip"
                  ref={badgeRef}
                  type="button"
                  aria-expanded={showHiddenTags}
                  onClick={e => {
                    e.stopPropagation();
                    setShowHiddenTags(prev => {
                      if (!prev) setIsOpen(false);
                      return !prev;
                    });
                  }}
                >
                  {getLimitTagsText(hiddenTagsCount)}
                </Button>
              </div>
            )}

            {/* Input */}
            {canAddMore && (
              <input
                ref={inputRef}
                type="text"
                value={inputDisplayValue}
                onChange={handleInputChange}
                onKeyDown={handleKeyDown}
                onFocus={() => openDropdown()}
                placeholder={inputPlaceholder}
                disabled={disabled}
                className={innerInputStyles}
              />
            )}
          </div>

          {/* Clear / Chevron — pinned right */}
          <div className={cn('flex shrink-0 items-center gap-1 self-stretch', !showChevron && 'pr-3')}>
            {showClearAll && (hasValue || inputValue.length > 0) && !disabled && isOpen && (
              <Button
                variant="transparent"
                size="icon-sm"
                type="button"
                onClick={handleClearAll}
                aria-label="Clear all"
              >
                <XmarkCircleIcon className="text-ods-text-secondary" />
              </Button>
            )}
            {showChevron ? (
              // The field's right edge at its full height, so a click beside the glyph toggles too. Out of the tab
              // order: from the keyboard the field opens with the arrow keys and closes with Escape.
              <Button
                variant="bare"
                size="wrap"
                type="button"
                tabIndex={-1}
                disabled={disabled}
                aria-label={isOpen ? 'Hide options' : 'Show options'}
                className="cursor-pointer self-stretch rounded-none pr-3 disabled:opacity-100 [&_svg]:size-4 md:[&_svg]:size-6"
                // The caret stays in the field: focus leaving it and coming back would open the list again.
                onMouseDown={e => e.preventDefault()}
                onClick={e => {
                  // Closed, the click is the field's own: it takes the focus and opens the list.
                  if (!isOpen) return;
                  e.stopPropagation();
                  handleOpenChange(false);
                }}
              >
                {trailingIcon}
              </Button>
            ) : (
              loading && trailingIcon
            )}
          </div>
        </div>
      </PopoverPrimitive.Anchor>

      <PopoverPrimitive.Content
        className={cn(
          'z-50 w-[var(--radix-popover-trigger-width)]',
          'rounded-[4px] border border-ods-border bg-ods-card',
          'flex max-h-[var(--radix-popper-available-height)] flex-col overflow-hidden',
          'data-[state=open]:animate-in data-[state=open]:fade-in-0 data-[state=open]:zoom-in-95',
          'data-[side=bottom]:slide-in-from-top-2 data-[side=top]:slide-in-from-bottom-2',
          dropdownClassName,
        )}
        // The gap is an offset, not a margin, so the collision padding counts it.
        sideOffset={8}
        align="start"
        // The anchor is the text field that raises the software keyboard, so
        // this list is always positioned with the keyboard up — see
        // useViewportCollisionPadding.
        collisionPadding={viewportPadding}
        // Every frame: iOS scrolls the field into view as the keyboard rises, and the list must follow it.
        updatePositionStrategy="always"
        onOpenAutoFocus={e => {
          e.preventDefault();
          inputRef.current?.focus();
        }}
        onInteractOutside={e => {
          // Don't close if clicking inside the anchor/input container
          if (containerRef.current?.contains(e.target as Node)) {
            e.preventDefault();
          }
        }}
      >
        <ScrollAreaPrimitive.Root className="flex min-h-0 flex-col overflow-hidden">
          <ScrollAreaPrimitive.Viewport className="max-h-[240px] min-h-0 w-full [&>div]:!block">
            {/* A listbox owns options only: while they are read the box is the loading region's (a status and
                hidden rows), with no listbox role around it. */}
            <div role={showLoadingRows ? undefined : 'listbox'}>
              {showLoadingRows ? (
                // The options while they are read: the list's own rows, a label bar each (`loadingText` is what a
                // screen reader hears).
                <LoadingRegion label={loadingText}>
                  <LoadingItems count={loadingRows}>
                    {() => (
                      <div className={AUTOCOMPLETE_OPTION_ROW_CLASS} aria-hidden data-loading-item>
                        <TextLineSkeleton type="inherit" className="w-2/3" />
                      </div>
                    )}
                  </LoadingItems>
                </LoadingRegion>
              ) : filteredOptions.length === 0 ? (
                showCreateOption ? (
                  isCreateTooLong ? (
                    <div className="flex h-11 min-w-0 items-center px-[var(--spacing-system-mf)] text-ods-error text-h5 md:h-12">
                      Maximum {maxCreateLength} characters
                    </div>
                  ) : (
                    <div
                      role="option"
                      aria-selected={false}
                      className={cn(
                        'flex h-11 min-w-0 cursor-pointer items-center px-[var(--spacing-system-mf)] transition-colors md:h-12',
                        'text-ods-accent text-h4',
                        'hover:bg-ods-bg-hover',
                      )}
                      onClick={handleCreate}
                    >
                      {/* text-current: the row owns the typography/color (accent), not the TruncateText defaults. */}
                      <TruncateText className="text-current">{`+ Create "${inputValue.trim()}"`}</TruncateText>
                    </div>
                  )
                ) : (
                  <div className="px-3 py-2 text-ods-text-secondary text-h6">
                    {freeSolo && inputValue.trim() ? (
                      <span>Press Enter to add &quot;{inputValue}&quot;</span>
                    ) : (
                      noOptionsText
                    )}
                  </div>
                )
              ) : (
                filteredOptions.map((option, index) => {
                  const isSelected = valueArray.includes(option.value);
                  const isHighlighted = index === highlightedIndex;

                  return (
                    <div
                      key={String(option.value)}
                      data-loading-item
                      role="option"
                      aria-selected={isSelected}
                      className={cn(
                        // `min-h` rather than a fixed height: an option may carry
                        // a second line, and a clipped one is worse than a taller row.
                        AUTOCOMPLETE_OPTION_ROW_CLASS,
                        'group/item cursor-pointer transition-colors',
                        isHighlighted && 'bg-ods-bg-surface',
                        isSelected ? 'text-ods-accent' : 'text-ods-text-primary',
                        !isHighlighted && 'hover:bg-ods-bg-hover',
                      )}
                      onClick={() => handleSelect(option)}
                      onMouseEnter={() => setHighlightedIndex(index)}
                    >
                      {renderOption ? (
                        renderOption(option, isSelected)
                      ) : (
                        <div className="flex w-full min-w-0 items-center justify-between gap-[var(--spacing-system-xsf)]">
                          <div className="flex min-w-0 flex-1 items-center gap-[var(--spacing-system-xsf)]">
                            {option.icon && (
                              <span className="flex size-5 shrink-0 items-center justify-center overflow-hidden [&_img]:size-full [&_img]:object-contain [&_svg]:size-full">
                                {option.icon}
                              </span>
                            )}
                            <div className="flex min-w-0 flex-1 flex-col">
                              {/* text-current: selection state colors the row (accent vs primary); inherit it. */}
                              <TruncateText className="text-current">{option.label}</TruncateText>
                              {typeof option.description === 'string' ? (
                                <TruncateText tone="secondary" variant="h6">
                                  {option.description}
                                </TruncateText>
                              ) : (
                                option.description
                              )}
                            </div>
                          </div>
                          <div className="flex shrink-0 items-center gap-[var(--spacing-system-xsf)]">
                            {isSelected && <CheckIcon className="text-ods-accent" size={20} />}
                            {onDeleteOption && !isSelected && (
                              <Button
                                variant="transparent"
                                size="icon-sm"
                                type="button"
                                aria-label={`Delete ${option.label}`}
                                onClick={e => {
                                  e.stopPropagation();
                                  onDeleteOption(option.value);
                                }}
                                disabled={isDeletingOption}
                              >
                                <TrashIcon className="text-ods-error" />
                              </Button>
                            )}
                          </div>
                        </div>
                      )}
                    </div>
                  );
                })
              )}
            </div>
          </ScrollAreaPrimitive.Viewport>
          <ScrollAreaPrimitive.Scrollbar className="hidden" orientation="vertical">
            <ScrollAreaPrimitive.Thumb />
          </ScrollAreaPrimitive.Scrollbar>
        </ScrollAreaPrimitive.Root>
      </PopoverPrimitive.Content>
    </PopoverPrimitive.Root>
  );

  if (inScope || fieldLoading)
    return <AutocompleteSkeleton label={label} labelVariant={labelVariant} className={className} />;

  return (
    <FieldWrapper
      label={label}
      labelVariant={labelVariant}
      error={error}
      errorSlot={'error' in props}
      className={className}
    >
      <div className="relative" ref={containerRef}>
        {popover}

        {/* Hidden tags popup — outside overflow-hidden; right-anchored to the field */}
        {multiple && showHiddenTags && hiddenTagsCount > 0 && (
          <HiddenTagsPopup
            ref={hiddenTagsPopupRef}
            items={hiddenTags}
            disabled={disabled}
            className="left-auto right-0"
            onRemove={value => {
              const newValue = valueArray.filter(v => v !== value);
              (props as AutocompleteMultipleProps<T>).onChange(newValue);
              if (typeof limitTagsProp === 'number' && newValue.length <= limitTagsProp) setShowHiddenTags(false);
            }}
          />
        )}

        {/* Off-screen measurement containers for auto-limit */}
        {multiple && (
          <div aria-hidden="true" className={MEASURE_LAYER_CLASS}>
            <span ref={textMeasureRef} aria-hidden="true" className="whitespace-nowrap text-h4">
              {inputPlaceholder}
            </span>
            <div ref={measureRef} aria-hidden="true" className="flex w-max gap-2">
              {selectedOptions.map(option => (
                <Tag
                  key={`m-${String(option.value)}`}
                  variant="outline"
                  labelClassName="max-w-[90px] truncate"
                  label={renderTag ? renderTag(option) : option.label}
                  onClose={() => {}}
                />
              ))}
            </div>
          </div>
        )}
      </div>
    </FieldWrapper>
  );
}

// Use overloaded signatures so TS can narrow single vs multiple based on the `multiple` prop
type AutocompleteComponent = {
  <T = string>(props: AutocompleteMultipleProps<T> & { ref?: ForwardedRef<HTMLDivElement> }): ReactElement;
  <T = string>(props: AutocompleteSingleProps<T> & { ref?: ForwardedRef<HTMLDivElement> }): ReactElement;
};

export const Autocomplete = forwardRef(AutocompleteInner) as AutocompleteComponent;
