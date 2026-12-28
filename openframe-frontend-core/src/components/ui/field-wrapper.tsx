'use client';

import { type ReactNode, forwardRef } from 'react';
import { cn } from '../../utils/cn';
import { Label } from './label';
import { RequiredMark } from './required-mark';

export interface FieldWrapperProps {
  /** Label text displayed above the field */
  label?: string;
  /**
   * `id` of the control the label names. Without it the label is decoration:
   * clicking it focuses nothing and assistive tech reads the field unnamed,
   * which is why every caller that cared was rendering its own <Label> instead
   * of using `label` here.
   */
  htmlFor?: string;
  /**
   * Status message displayed below the field, on ONE line, ellipsized on
   * overflow (full text via the native `title`).
   *
   * It is positioned OUT OF FLOW (absolute, hanging below the wrapper), so it
   * never changes the field's height when it appears — the same treatment
   * `CheckboxBlock` uses. That holds only while the wrapper is already a box
   * when the message arrives — see `errorSlot`. The trade is that it overlaps whatever sits directly
   * below: a form stacking fields needs at least ~20px of vertical gap (e.g.
   * `gap-[var(--spacing-system-lf)]`) for the message to land in clear space.
   */
  error?: string;
  /** Color variant for the message: "error" (red), "warning" (yellow), "success" (green) or "muted" (grey) */
  errorVariant?: 'error' | 'warning' | 'success' | 'muted';
  /**
   * The field is wired for a message: `error` may arrive later, so render the
   * positioned box from the FIRST render instead of only once it does.
   *
   * Without a label the wrapper is `display: contents` while `error` is empty
   * and a box once it is set — and the parent's spacing lands on a box but not
   * on `contents`: a `space-y-*` margin, a flex row's sizing. So the control
   * moved by that spacing the moment a message came, and back when it went.
   * The controls pass this whenever the caller wrote an `error` attribute at
   * all (`error={undefined}` included): those are exactly the call sites whose
   * layout could flip, and a box there is the layout they already got on error.
   */
  errorSlot?: boolean;
  /**
   * Label scale. Default is the standard form-label scale (text-h6).
   * 'large' (text-h4) is for screens whose design specifies body-scale field
   * titles (e.g. the devices New Device page) — opt in per call site, the
   * default stays the converged small scale.
   */
  labelVariant?: 'default' | 'large';
  /**
   * Marks the label with the `RequiredMark` `ContactForm` draws on its required
   * fields, so a form mixing both never shows two conventions. Visual only — the
   * CONTROL carries `required`/`aria-required` for assistive tech; the star is
   * `aria-hidden`.
   */
  required?: boolean;
  /** Additional className for the outer wrapper */
  className?: string;
  children: ReactNode;
}

/**
 * The id `FieldWrapper` gives its label when it names a control (`htmlFor`), so
 * a control that a `<label for>` cannot name (a group of chips) can point at it
 * with `aria-labelledby`.
 */
export const fieldLabelId = (htmlFor: string): string => `${htmlFor}-label`;

/** The id `FieldWrapper` gives its message when it names a control (`htmlFor`): the control's `aria-describedby`. */
export const fieldErrorId = (htmlFor: string): string => `${htmlFor}-error`;

const errorVariantClasses = {
  error: 'text-ods-error',
  warning: 'text-ods-warning',
  success: 'text-ods-success',
  muted: 'text-ods-text-secondary',
} as const;

const FieldWrapper = forwardRef<HTMLDivElement, FieldWrapperProps>(
  (
    {
      label,
      htmlFor,
      error,
      errorVariant = 'error',
      errorSlot = false,
      labelVariant = 'default',
      required = false,
      className,
      children,
    },
    ref,
  ) => {
    const hasChrome = label != null || error != null || errorSlot;
    // No label and no error: the control is rendered as it is, with no element around it. A \`display: contents\`
    // wrapper drew no box but still sat between the control and its container, so a container that spaces its
    // children with margins (\`space-y-*\`) put the margin on the wrapper, where it does nothing: the control touched
    // the one above it. A className keeps the wrapper (it may set the field's own display or placement).
    if (!hasChrome && !className) return <>{children}</>;

    return (
      <div ref={ref} className={cn(hasChrome ? 'relative flex w-full flex-col' : 'contents', className)}>
        {label && (
          // Default is text-h6, NOT text-h4: `Field` (ui/field.tsx) renders its label via
          // `Label variant="small"` = text-h6, and every form that mixes
          // Field-wrapped controls with `label=`-prop controls showed two label
          // sizes side by side — the exact inconsistency the admin editors kept
          // reporting. One label scale, owned here and in Field together.
          <Label
            id={htmlFor ? fieldLabelId(htmlFor) : undefined}
            className="mb-1"
            htmlFor={htmlFor}
            variant={labelVariant}
          >
            {label}
            {required && <RequiredMark />}
          </Label>
        )}
        {children}
        {error && (
          <p
            id={htmlFor ? fieldErrorId(htmlFor) : undefined}
            className={cn(
              'absolute bottom-0 left-0 right-0 translate-y-full truncate text-h6',
              errorVariantClasses[errorVariant],
            )}
            title={error}
          >
            {error}
          </p>
        )}
      </div>
    );
  },
);
FieldWrapper.displayName = 'FieldWrapper';

export { FieldWrapper };
