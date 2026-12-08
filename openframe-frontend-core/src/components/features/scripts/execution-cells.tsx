'use client';

import type { ReactNode } from 'react';
import { cn } from '../../../utils/cn';
import { AgentMark } from '../../agent-mark';
import { MonitorIcon } from '../../icons-v2-generated/devices/monitor-icon';
import { TextLineSkeleton } from '../../loading/unified-skeleton';
import { DataTableCell, type DataTableCellLeading } from '../../ui/data-table/data-table-cell';
import { useLoadingScope } from '../../ui/loading-scope';
import { Tag } from '../../ui/tag';
import { TruncateText } from '../../ui/truncate-text';
import { GridTextWithDetailCell } from '../feature-table-grid-cells';
import { scriptExecutionFailureHint, scriptExecutionFailureReason, scriptExecutionStatus } from './execution-status';

/**
 * The cells of the Execution History (Figma 155:38356) and the Result block
 * of an execution's page. Each takes display values: the product maps its
 * Relay records into them and keeps what only it has (links to an employee
 * page, the deleted-user avatar) as slots.
 */

/**
 * The chip a source draws beside the person an execution ran for, or `null` where it draws none. The ONE place that
 * says which sources have a chip: the badge draws it, and a grid cell asks it whether there is a tag to make room for.
 * Labels are sentence case here; the Tag's h5 type scale uppercases them.
 */
function executionSourceChip(source: string | null | undefined): { label: string; icon?: ReactNode } | null {
  if (source === 'SCHEDULED') return { label: 'Scheduled' };
  // Mingo's own mark, the way the product stamps it everywhere else.
  if (source === 'AI_ASSISTANT') return { label: 'Mingo', icon: <AgentMark agent="mingo" className="size-4" /> };
  // MANUAL draws nothing: the person is the technician who clicked Run, so a chip would restate the name.
  return null;
}

/** How an execution was dispatched, as the chip beside the person it ran for. */
export function ExecutionSourceBadge({ source, className }: { source: string | null | undefined; className?: string }) {
  const chip = executionSourceChip(source);
  if (!chip) return null;
  // A `span`: the chip sits inside a line of text. It never shrinks; the name beside it ellipsizes.
  return <Tag as="span" variant="outline" className={cn('shrink-0', className)} label={chip.label} icon={chip.icon} />;
}

/**
 * The Execution column: when it was dispatched over its id. The date filter
 * sits on this column's header because its first line is that date.
 */
export function ExecutionTimestampCell({ timestamp, executionId }: { timestamp: string; executionId: string }) {
  return (
    <div className="flex min-w-0 flex-col justify-center gap-1">
      <TruncateText>{timestamp}</TruncateText>
      <TruncateText variant="h6" tone="secondary">
        {executionId}
      </TruncateText>
    </div>
  );
}

/** The props of a status cell: the status, and why OpenFrame could not run the script when it failed. */
interface ExecutionStatusCellProps {
  status: string | null | undefined;
  /** The product's `failureReason`, set only with FAILED: shown beside the tag. */
  failureReason?: string | null;
}

/**
 * The status as its tag: the same short list the status filter offers, so a tag always names a filter option. The
 * tag is never cut; what gives way is the reason beside it.
 */
function ExecutionStatusTag({ status }: { status: string | null | undefined }) {
  const presentation = scriptExecutionStatus(status);
  return (
    <Tag as="span" label={presentation?.label ?? String(status ?? '')} variant={presentation?.variant ?? 'grey'} />
  );
}

/**
 * A status as its tag, with a failed run's reason beside it in body type and the primary tone: the reason is what the
 * reader came for, so it reads as a value, not as a muted caption. A narrow cell (a card row, the execution page) puts
 * the reason on the next line instead of cutting it.
 */
export function ExecutionStatusCell({ status, failureReason }: ExecutionStatusCellProps) {
  const reason = scriptExecutionFailureReason(failureReason);
  return (
    <div className="flex min-w-0 flex-wrap items-center gap-x-[var(--spacing-system-xsf)] gap-y-[var(--spacing-system-xxs)]">
      <ExecutionStatusTag status={status} />
      {reason && (
        <span data-part="reason" className="text-ods-text-primary text-h6">
          {reason}
        </span>
      )}
    </div>
  );
}

/** What a failed run's reason means and what to do next, as a muted line; nothing for a run with no known reason. */
export function ExecutionFailureHint({ failureReason }: { failureReason?: string | null }) {
  const hint = scriptExecutionFailureHint(failureReason);
  if (!hint) return null;
  return (
    <p data-part="hint" className="text-ods-text-secondary text-h6">
      {hint}
    </p>
  );
}

/**
 * The status of an execution's own page: the status cell, and under it what a failed run's reason means. A list row
 * draws the cell alone.
 */
export function ExecutionStatusDetail({ status, failureReason }: ExecutionStatusCellProps) {
  return (
    <div className="flex min-w-0 flex-col gap-[var(--spacing-system-xxs)]">
      <ExecutionStatusCell status={status} failureReason={failureReason} />
      <ExecutionFailureHint failureReason={failureReason} />
    </div>
  );
}

/**
 * The device an execution ran on, with its customer under it. The icon rides
 * with the name only; the customer line starts under the icon, as the design
 * has it. `name` is a node so a host can draw its own empty mark.
 */
export function ExecutionDeviceCell({ name, organization }: { name: ReactNode; organization?: string | null }) {
  // While the row is read (a loading scope) the customer line is drawn too: its loading form is a bar.
  const loading = useLoadingScope();
  return (
    <div className="flex min-w-0 flex-col justify-center gap-1">
      <div className="flex min-w-0 items-center gap-1">
        <MonitorIcon className="size-6 shrink-0 text-ods-text-secondary" />
        {/* So the name shrinks and ellipsizes next to the icon. */}
        <div className="min-w-0 flex-1">{typeof name === 'string' ? <TruncateText>{name}</TruncateText> : name}</div>
      </div>
      {(organization || loading) && (
        <TruncateText variant="h6" tone="secondary">
          {organization ?? ''}
        </TruncateText>
      )}
    </div>
  );
}

/**
 * Who an execution ran for, with the chip of what dispatched it: a schedule or
 * Mingo runs on a technician's behalf, so the chip qualifies the name instead
 * of standing in for it. The script's name is the second line where a list
 * runs several scripts (a schedule's); a script's own list leaves it out.
 * The avatar and the name are slots: the product links the name to the
 * person's page and draws a deleted account its own way.
 */
export function ExecutionInitiatorCell({
  avatar,
  name,
  source,
  scriptName,
}: {
  avatar: ReactNode;
  name: ReactNode;
  source?: string | null;
  scriptName?: string | null;
}) {
  return (
    <div className="flex min-w-0 flex-1 items-center gap-[var(--spacing-system-xsf)]">
      {avatar}
      <div className="flex min-w-0 flex-1 flex-col justify-center">
        <div className="flex min-w-0 items-center gap-[var(--spacing-system-xxs)]">
          {typeof name === 'string' ? <TruncateText>{name}</TruncateText> : name}
          <ExecutionSourceBadge source={source} />
        </div>
        {scriptName && (
          <TruncateText variant="h6" tone="secondary">
            {scriptName}
          </TruncateText>
        )}
      </div>
    </div>
  );
}

/** The Result column: the first two lines of what the run printed, or the host's empty mark. */
export function ExecutionResultCell({ result, empty = null }: { result?: string | null; empty?: ReactNode }) {
  // While the row is read (a loading scope) the output is two bars (`TruncateText`'s own loading form).
  const loading = useLoadingScope();
  return result || loading ? <TruncateText lines={2}>{result ?? ''}</TruncateText> : <>{empty}</>;
}

/*
 * The same cells in the grid layout: one 48px line each, the card cell's second line after its first. Where that
 * second line is long (an id, a customer) the cell is `GridTextWithDetailCell`: the subject keeps its width and the
 * detail is the part a narrow column cuts.
 * A row still being read (a host's placeholder row in a loading scope) has no field yet: the main text is then empty,
 * never absent, so the cell draws its bar.
 */

const GRID_ICON_CLASS = 'size-5';

/** When an execution was dispatched, with its id beside it. The time stays whole; the id is the part cut. */
export function ExecutionTimestampGridCell({ timestamp, executionId }: { timestamp: string; executionId: string }) {
  return <GridTextWithDetailCell text={timestamp || ''} detail={executionId || undefined} />;
}

/**
 * A status as its tag, with a failed run's reason beside it (the grid row has one 48px line, too short for a tag over
 * a second line). The column is wide enough for every reason; one a user narrows it under is cut, its whole value in
 * a tooltip, and the row opens the execution's page, which shows it whole.
 */
export function ExecutionStatusGridCell({ status, failureReason }: ExecutionStatusCellProps) {
  const reason = scriptExecutionFailureReason(failureReason);
  // Not `DataTableCell`: a tag-only cell there mutes its side text and cuts it without a tooltip.
  return (
    <div className="flex min-w-0 flex-1 items-center gap-[var(--spacing-system-xsf)]">
      <span data-part="tag" className="flex shrink-0">
        <ExecutionStatusTag status={status} />
      </span>
      {reason && (
        <span data-part="reason" className="flex min-w-0">
          <TruncateText as="span" variant="h6" tone="primary">
            {reason}
          </TruncateText>
        </span>
      )}
    </div>
  );
}

/** The device an execution ran on, with its customer beside it. The device stays whole; the customer is the part cut. */
export function ExecutionDeviceGridCell({ name, organization }: { name: string; organization?: string | null }) {
  return (
    <div className="flex min-w-0 flex-1 items-center gap-[var(--spacing-system-xsf)]">
      <span data-part="leading" className="flex size-5 shrink-0 items-center justify-center text-ods-text-secondary">
        <MonitorIcon className={GRID_ICON_CLASS} />
      </span>
      <GridTextWithDetailCell text={name || ''} detail={organization || undefined} />
    </div>
  );
}

/**
 * Who an execution ran for: the avatar, the name, the chip of what dispatched it, and the script's name where a list
 * runs several. The grid's cell is text, so the name is not a link here: the row opens the execution.
 *
 * This one stays `DataTable.Cell`, which draws the avatar and the chip: beside a long script name the person's name
 * keeps its first characters and the chip is never cut.
 */
export function ExecutionInitiatorGridCell({
  leading,
  name,
  source,
  scriptName,
}: {
  /** The person's avatar (`{ type: 'avatar', src, name }`), or the host's own mark for a deleted account. */
  leading?: DataTableCellLeading;
  name: string;
  source?: string | null;
  scriptName?: string | null;
}) {
  return (
    <DataTableCell
      leading={leading}
      text={name || ''}
      // No chip, no tag: an empty tag would still take its gap in the line.
      tag={executionSourceChip(source) ? <ExecutionSourceBadge source={source} /> : undefined}
      secondary={scriptName || undefined}
    />
  );
}

/** The Result column in one line: what the run printed, or the host's empty mark. */
export function ExecutionResultGridCell({ result, empty = null }: { result?: string | null; empty?: ReactNode }) {
  // While the row is read (a loading scope) the output is a bar (the text's own loading form).
  const loading = useLoadingScope();
  return result || loading ? <DataTableCell text={result ?? ''} /> : <>{empty}</>;
}

/**
 * What an execution printed, as its page shows it: the whole output with its
 * line breaks, labelled "Result". A run still in flight with nothing printed
 * yet says so (its page polls, so the output streams in) instead of a dead
 * end; a finished run with no output shows the host's empty mark.
 */
export function ScriptExecutionResult({
  result,
  inFlight = false,
  empty,
  loading: loadingProp = false,
  className,
}: {
  result?: string | null;
  inFlight?: boolean;
  empty: ReactNode;
  /** The execution is still being read: the output is one `text-h4` line, the "Result" caption real. A loading
   *  scope does the same. */
  loading?: boolean;
  className?: string;
}) {
  // ONE switch: while the execution is read the output line is its skeleton; the caption is copy.
  const loading = useLoadingScope() || loadingProp;
  return (
    <div className={cn('flex flex-col gap-[var(--spacing-system-xxs)] p-[var(--spacing-system-m)]', className)}>
      {loading ? (
        <TextLineSkeleton type="h4" className="w-3/4 max-w-full" />
      ) : result ? (
        <div className="whitespace-pre-wrap break-words text-ods-text-primary text-h4">{result}</div>
      ) : (
        <div className="text-ods-text-secondary text-h4">{inFlight ? 'Waiting for output…' : empty}</div>
      )}
      <div className="text-ods-text-secondary text-h6">Result</div>
    </div>
  );
}
