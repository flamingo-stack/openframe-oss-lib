'use client';

import type { ReactNode } from 'react';
import type { ChatRuntime } from '../../../contexts/chat-runtime-context';
import { Ellipsis01Icon } from '../../icons-v2-generated/interface/ellipsis-01-icon';
import { ExternalLinkIcon } from '../../icons-v2-generated/interface/external-link-icon';
import { ActionsMenuDropdown, type ActionsMenuGroup } from '../../ui/actions-menu';
import { Button } from '../../ui/button';
import { FloatingTooltip } from '../../ui/floating-tooltip';
import type { ChatRef } from '../chat-ref.types';
import { InlineChip, type InlineChipAnchor } from '../inline-chip';
import { NavLinkAnchorViaRuntime } from '../nav-link-anchor-via-runtime';
import { type RecordActionHandlers, useInMessageRecordLink, useRecordActions } from '../record-actions';
import type { RecordLinkTarget } from '../utils/card-destination';
import { RecordAnchor } from './record-anchor';

/**
 * A record chip's "⋯": the button that opens the record's menu, set in the chip's `trailing` slot (`InlineChip`), so
 * the name and its actions are one box. `label` names the record for the button's accessible name.
 */
function RecordChipMenu({ menuGroups, label }: { menuGroups: ActionsMenuGroup[]; label: string }) {
  const ariaLabel = `Actions for ${label}`;
  return (
    <ActionsMenuDropdown
      groups={menuGroups}
      triggerAriaLabel={ariaLabel}
      onCloseAutoFocus={event => event.preventDefault()}
      customTrigger={
        <Button
          variant="transparent"
          type="button"
          aria-label={ariaLabel}
          className="!h-auto !min-h-0 !w-auto !min-w-0 !p-0 align-[-0.2em] text-ods-text-secondary hover:bg-transparent hover:text-ods-text-primary"
        >
          <Ellipsis01Icon className="size-4" />
        </Button>
      }
    />
  );
}

/** A record's chip over a destination already resolved: its name, its link, and its menu or its new-tab control. */
export function RecordChipBox({
  record,
  label,
  destination,
  runtime,
  menuOf,
}: {
  record: ChatRef;
  label: string;
  destination: RecordLinkTarget | null;
  runtime: ChatRuntime;
  /** The record's menu rows, which its type decides (the card dispatch's `recordChipMenu`). */
  menuOf: (record: ChatRef, handlers: RecordActionHandlers, runtime: ChatRuntime) => ActionsMenuGroup[] | undefined;
}) {
  const handlers = useRecordActions();
  const inMessage = useInMessageRecordLink();
  const menuGroups = inMessage ? menuOf(record, handlers, runtime) : undefined;
  const trailing = menuGroups ? (
    <RecordChipMenu menuGroups={menuGroups} label={label} />
  ) : !inMessage && destination && runtime.navigation.opensTabs !== false ? (
    <FloatingTooltip content="Open in new tab" side="top" as="span">
      <NavLinkAnchorViaRuntime
        href={destination.url}
        targetPlatform={destination.targetPlatform}
        hostRoute={destination.hostRoute}
        openIn="new-tab"
        aria-label="Open in new tab"
        className="text-inherit no-underline hover:text-ods-text-primary [&_svg]:inline [&_svg]:size-4 [&_svg]:align-[-0.2em]"
      >
        <ExternalLinkIcon />
      </NavLinkAnchorViaRuntime>
    </FloatingTooltip>
  ) : undefined;
  return (
    <InlineChip
      label={label}
      link={
        destination
          ? (content: ReactNode, anchor: InlineChipAnchor) => (
              <RecordAnchor
                destination={destination}
                className="text-inherit no-underline"
                ariaLabel={anchor.label}
                ariaHidden={anchor.hidden}
                tabIndex={anchor.hidden ? -1 : undefined}
              >
                {content}
              </RecordAnchor>
            )
          : undefined
      }
      trailing={trailing}
    />
  );
}
