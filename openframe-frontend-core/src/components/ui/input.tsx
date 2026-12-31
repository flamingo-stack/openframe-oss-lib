'use client';

import { Loader2 } from 'lucide-react';
import { type InputHTMLAttributes, type ReactNode, forwardRef } from 'react';
import { cn } from '../../utils/cn';
import { FieldValueSkeleton } from './field-value-skeleton';
import { FieldWrapper } from './field-wrapper';
import { INPUT_HEIGHT_CLASS, INPUT_RADIUS_CLASS } from './input-styles';
import { Label } from './label';
import { useLoadingScope } from './loading-scope';

export interface InputProps extends InputHTMLAttributes<HTMLInputElement> {
  /** When true, renders error border & ring */
  invalid?: boolean;
  /** Element displayed at the start (left) of the input */
  startAdornment?: ReactNode;
  /** Element displayed at the end (right) of the input */
  endAdornment?: ReactNode;
  /** Label text displayed above the input */
  label?: string;
  /** Label scale forwarded to FieldWrapper ('large' = text-h4 for designs with body-scale field titles) */
  labelVariant?: 'default' | 'large';
  /** Status message displayed below the input */
  error?: string;
  /** Color variant for the message: "error" (red), "warning" (yellow), "success" (green) or "muted" (grey).
      Only "error" and "warning" mark the field invalid (colored border). */
  errorVariant?: 'error' | 'warning' | 'success' | 'muted';
  /** An action on the field is in progress (e.g. a check of what was typed): a spinner as the end adornment. Not a
   *  loading state: the field's own loading state is a loading scope's (the label and adornments drawn for real, the
   *  value a bar in the field's box). */
  pending?: boolean;
  /** @deprecated Use `pending`: this is an action's spinner, not the field's loading state (a loading scope). */
  loading?: boolean;
  /** The value is typed by the person (a search or filter box), never read: drawn as is in a loading scope. */
  userValue?: boolean;
  /**
   * `cell`: the field for a table cell, 32px tall with the body's smaller type and no fill until hovered, so it sits
   * inside a 48px row (a form's field is 48px, the whole row). `SelectTrigger` takes the same.
   * `row`: the field IS a row of a bordered block (the last answer of a question in a chat): a field's height, square,
   * with no border of its own and 20px adornments. Default `field`.
   */
  density?: 'field' | 'cell' | 'row';
}

const invalidBorderClasses = {
  error: 'border-ods-error hover:border-ods-error has-[:focus]:border-ods-error',
  warning: '!border-ods-warning hover:!border-ods-warning has-[:focus]:!border-ods-warning',
} as const;

const Input = forwardRef<HTMLInputElement, InputProps>((allProps, ref) => {
  const {
    className,
    type,
    invalid = false,
    startAdornment,
    endAdornment,
    label,
    labelVariant,
    error,
    errorVariant = 'error',
    pending: pendingProp = false,
    loading: deprecatedLoading = false,
    userValue = false,
    density = 'field',
    ...props
  } = allProps;
  const cell = density === 'cell';
  const row = density === 'row';
  const adornmentSize = row ? '[&_svg]:size-5' : '[&_svg]:size-4 md:[&_svg]:size-6';
  const pending = pendingProp || deprecatedLoading;
  // Wired for a message even while `error` is undefined — see `FieldWrapper.errorSlot`.
  const errorSlot = 'error' in allProps;
  // success/muted are informational — they never paint the invalid border
  const variantIsInvalid = errorVariant === 'error' || errorVariant === 'warning';
  const isInvalid = invalid || (!!error && variantIsInvalid);
  // ONE switch: in a page's loading state the field draws its box, its label and adornments for real, and its value
  // as a bar (the placeholder hidden). The input stays mounted, hidden, so nothing re-registers when the scope ends.
  const inScope = useLoadingScope() && !userValue;

  // Range inputs get a clean slider rendering — no label wrapper, borders, or adornments
  if (type === 'range') {
    const rangeInput = (
      <input
        type="range"
        className={cn(
          'h-1 w-full cursor-pointer appearance-none rounded-full bg-ods-text-primary/30',
          // Webkit (Chrome/Safari) thumb
          '[&::-webkit-slider-thumb]:appearance-none',
          '[&::-webkit-slider-thumb]:h-3 [&::-webkit-slider-thumb]:w-3',
          '[&::-webkit-slider-thumb]:rounded-full [&::-webkit-slider-thumb]:bg-ods-text-primary',
          '[&::-webkit-slider-thumb]:cursor-pointer [&::-webkit-slider-thumb]:shadow-sm',
          // Firefox thumb
          '[&::-moz-range-thumb]:h-3 [&::-moz-range-thumb]:w-3',
          '[&::-moz-range-thumb]:rounded-full [&::-moz-range-thumb]:bg-ods-text-primary',
          '[&::-moz-range-thumb]:cursor-pointer [&::-moz-range-thumb]:border-0',
          // Firefox track
          '[&::-moz-range-track]:bg-transparent',
          // Disabled
          'disabled:cursor-not-allowed disabled:opacity-50',
          className,
        )}
        ref={ref}
        {...props}
      />
    );
    return label ? (
      <FieldWrapper
        label={label}
        labelVariant={labelVariant}
        error={error}
        errorVariant={errorVariant}
        errorSlot={errorSlot}
      >
        {rangeInput}
      </FieldWrapper>
    ) : (
      rangeInput
    );
  }

  const content = (
    <Label
      variant="surface"
      data-invalid={isInvalid || undefined}
      className={cn(
        // Layout & spacing
        'flex w-full cursor-text items-center gap-2',
        cell ? 'h-8 px-2 md:h-8' : cn('px-3', INPUT_HEIGHT_CLASS),
        !row && cn('border', INPUT_RADIUS_CLASS),
        // Focus-within states
        'has-[:focus-visible]:outline-none',
        'group',
        // Animations & touch UX
        'transition-colors duration-200',
        // Theme palette
        cell
          ? 'border-transparent bg-transparent has-[:focus]:border-ods-accent'
          : 'border-ods-border bg-ods-card has-[:focus]:border-ods-accent',
        // Hover & active (not disabled)
        !props.disabled &&
          'hover:border-ods-border-hover hover:bg-ods-bg-hover active:border-ods-border-active active:bg-ods-bg-active',
        // Disabled. The adornments (and any icon inside them) carry their own
        // `text-ods-text-secondary`, so grey them from here — a disabled field
        // must read as one flat colour, not grey text next to a live icon.
        // Scoped to the DIRECT span children (the two adornment wrappers): a
        // descendant rule would also repaint whatever the caller renders INSIDE
        // an adornment, which is passed verbatim precisely so it can own its
        // colour (a `Tag` there went invisible against its own fill).
        props.disabled && '!cursor-not-allowed bg-ods-bg',
        '[&>span]:has-[:disabled]:text-ods-text-disabled [&_svg]:has-[:disabled]:text-ods-text-disabled',
        // Invalid
        isInvalid && invalidBorderClasses[variantIsInvalid ? errorVariant : 'error'],
        className,
      )}
    >
      {startAdornment && (
        <span
          className={cn(
            'flex-shrink-0 text-ods-text-secondary transition-colors duration-200 text-h6 group-has-[:focus]:text-ods-accent group-data-[invalid]:text-ods-error',
            adornmentSize,
          )}
        >
          {startAdornment}
        </span>
      )}
      {inScope && <FieldValueSkeleton />}
      <input
        type={type}
        hidden={inScope || props.hidden}
        className={cn(
          // Layout
          'min-w-0 flex-1 border-none bg-transparent outline-none',
          // Typography (a cell's field: the body's smaller type)
          cell ? 'text-h6' : 'text-h4',
          // Colors
          'text-ods-text-primary placeholder:text-ods-text-secondary',
          // File input adjustments
          'file:border-0 file:bg-transparent',
          // Disabled
          'disabled:cursor-not-allowed disabled:text-ods-text-disabled disabled:placeholder:text-ods-border',
          // Touch
          'touch-manipulation',
          // Autofill override
          '[&:-webkit-autofill]:[-webkit-box-shadow:0_0_0_9999px_transparent_inset] [&:-webkit-autofill]:[-webkit-text-fill-color:var(--color-text-primary)] [&:-webkit-autofill]:[caret-color:var(--color-text-primary)] [&:-webkit-autofill]:[transition:background-color_9999s_ease-in-out_0s]',
        )}
        ref={ref}
        {...props}
      />
      {pending && <Loader2 className="size-4 flex-shrink-0 animate-spin text-ods-text-secondary md:size-6" />}
      {!pending && endAdornment && (
        <span
          className={cn(
            'flex-shrink-0 text-ods-text-secondary transition-colors duration-200 text-h6 group-has-[:focus]:text-ods-accent group-data-[invalid]:text-ods-error',
            adornmentSize,
          )}
        >
          {endAdornment}
        </span>
      )}
    </Label>
  );

  return (
    <FieldWrapper
      label={label}
      labelVariant={labelVariant}
      error={error}
      errorVariant={errorVariant}
      errorSlot={errorSlot}
    >
      {content}
    </FieldWrapper>
  );
});
Input.displayName = 'Input';

export { Input };
