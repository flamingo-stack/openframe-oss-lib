'use client';

import type { ReactNode } from 'react';
import { cn } from '../../../utils/cn';
import { FloatingTooltip } from '../floating-tooltip';
import { SquareAvatar } from '../square-avatar';
import { Tag } from '../tag';
import { TruncateText } from '../truncate-text';

/** What sits at the start of a grid cell: an icon, a picture (a company logo) or a person's avatar. */
export type DataTableCellLeading =
  | { type: 'icon'; icon: ReactNode }
  | { type: 'image'; src?: string | null; alt: string }
  | { type: 'avatar'; src?: string | null; name: string };

export interface DataTableCellProps {
  /** The icon, picture or avatar before the text. */
  leading?: DataTableCellLeading;
  /** The cell's main text: one line, cut with an ellipsis, its full value in a tooltip when cut. */
  text?: string;
  /** The main text's tone. `secondary` mutes it: a row whose subject is gone (an expired recording). Default `primary`. */
  tone?: 'primary' | 'secondary';
  /** The cell's tag (a status). Never cut: the text beside it gives way first. */
  tag?: ReactNode;
  /**
   * The main text takes only its own width, so the tag and the secondary text sit right after it instead of at the
   * line's end (a name with its status beside it). On a short line the main text gives way first, down to about 5rem
   * (or its own width, if shorter); past that the tag gives way, cut by its own label's ellipsis, so neither ever
   * vanishes. Default `false`: the main text takes the line and the tag is never cut.
   */
  hugText?: boolean;
  /** A small mark right after the tags (an outdated-agent icon). Never cut, with or without `hugText`. */
  mark?: ReactNode;
  /** Labels of the tags that do not fit: drawn as one grey `+N` tag that lists them on hover. */
  moreTags?: string[];
  /**
   * The cell's second line, under the main text: a detail, a time, an email, a reason. Muted, one line, cut with an
   * ellipsis when the column is narrow, its full value in a tooltip; the column states `meta.gridSecondLine` so the
   * table's rows are tall enough for two lines (64px). A cell with no main text (a tag alone) never stacks: its
   * secondary text is a short value beside the tag on the same line ("85", "1 hour ago"), as a lozenge's metric is.
   */
  secondary?: string;
  /**
   * The second line's tone. `warning` marks one worth a look (users no customer claims, seats left unused).
   * Default `secondary`.
   */
  secondaryTone?: 'secondary' | 'warning';
  /** A small mark at the end of the line (an unread dot). */
  trailing?: ReactNode;
  className?: string;
}

/** `hugText`: the main text gives way before anything beside it (the tag's own floor below is what stops it). */
export const DATA_TABLE_CELL_HUG_TEXT_CLASS = 'flex-[0_9999_auto]';

/**
 * `hugText`: the tag's box. It may shrink (its label cuts itself), but never so far that it takes more than the line
 * less about 5rem: that is the main text's floor. A main text shorter than that keeps its own width; the room it leaves
 * goes to the end of the line, never between the text and the tag.
 */
export const DATA_TABLE_CELL_HUG_TAG_CLASS = 'flex min-w-0 max-w-[calc(100%_-_5rem_-_var(--spacing-system-xxs))]';

/**
 * The content of one grid-table cell (the design's `table/cell`): a first line (the main text, its tag, the `+N` tag,
 * a mark) and, when there is one, a second line under it (`secondary`). The cell's box (its 48px height, inset,
 * dividers and fill) is the table's; this is what goes in it.
 *
 * What gives way when the column is narrow: the main text and the second line, each cut with an ellipsis and shown
 * whole in a tooltip. A tag, the `+N` tag and the leading mark never shrink.
 */
export function DataTableCell({
  leading,
  text,
  tone = 'primary',
  tag,
  hugText = false,
  mark,
  moreTags,
  secondary,
  secondaryTone = 'secondary',
  trailing,
  className,
}: DataTableCellProps) {
  const hasText = text !== undefined;
  const hiddenTags = moreTags?.length ? moreTags : null;

  return (
    <div className={cn('flex min-w-0 flex-1 items-center gap-[var(--spacing-system-xsf)]', className)}>
      {leading && <Leading leading={leading} />}
      <div className="flex min-w-0 flex-1 flex-col justify-center overflow-hidden">
        <div data-part="line" className="flex min-w-0 items-center gap-[var(--spacing-system-xxs)] overflow-hidden">
          {hasText && (
            <TruncateText
              as="span"
              variant="h4"
              tone={tone}
              triggerClassName={hugText ? DATA_TABLE_CELL_HUG_TEXT_CLASS : 'flex-1'}
            >
              {text}
            </TruncateText>
          )}
          {tag != null && tag !== false && (
            <span data-part="tag" className={hugText ? DATA_TABLE_CELL_HUG_TAG_CLASS : 'flex shrink-0'}>
              {tag}
            </span>
          )}
          {hiddenTags && (
            <FloatingTooltip
              as="span"
              side="top"
              triggerClassName="flex shrink-0"
              content={
                <span className="flex flex-col gap-[var(--spacing-system-xxs)]">
                  {hiddenTags.map(label => (
                    <span key={label}>{label}</span>
                  ))}
                </span>
              }
            >
              <Tag as="span" variant="grey" data-part="more" label={`+${hiddenTags.length}`} />
            </FloatingTooltip>
          )}
          {mark != null && mark !== false && (
            <span data-part="mark" className="flex shrink-0">
              {mark}
            </span>
          )}
          {secondary !== undefined && !hasText && (
            <span
              data-part="secondary"
              className={cn(
                'min-w-0 flex-1 truncate whitespace-nowrap text-h6',
                secondaryTone === 'warning' ? 'text-ods-warning' : 'text-ods-text-secondary',
              )}
            >
              {secondary}
            </span>
          )}
        </div>
        {secondary !== undefined && hasText && (
          <span data-part="secondary" className="flex min-w-0">
            <TruncateText
              as="span"
              variant="h6"
              tone="secondary"
              className={secondaryTone === 'warning' ? 'text-ods-warning' : undefined}
            >
              {secondary}
            </TruncateText>
          </span>
        )}
      </div>
      {trailing != null && trailing !== false && (
        <span data-part="trailing" className="flex shrink-0">
          {trailing}
        </span>
      )}
    </div>
  );
}

function Leading({ leading }: { leading: DataTableCellLeading }) {
  if (leading.type === 'icon') {
    return (
      <span data-part="leading" className="flex size-5 shrink-0 items-center justify-center text-ods-text-secondary">
        {leading.icon}
      </span>
    );
  }
  if (leading.type === 'image') {
    return (
      <SquareAvatar
        data-part="leading"
        size="sm"
        variant="square"
        fit="contain"
        className="rounded-sm"
        src={leading.src ?? undefined}
        alt={leading.alt}
        fallback={leading.alt}
      />
    );
  }
  return (
    <SquareAvatar
      data-part="leading"
      size="sm"
      variant="round"
      src={leading.src ?? undefined}
      alt={leading.name}
      fallback={leading.name}
    />
  );
}
