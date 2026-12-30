'use client';

/**
 * When the composer's `/` list and its record picker show (the combobox rule), and what picking or closing the record
 * picker writes into the draft.
 *
 * Only while the focus is in the composer (the editor or one of them): leaving closes them, coming back opens them
 * again. Esc closes one until the draft changes or the focus leaves and comes back, never just until the focus returns
 * from the picker it closed: moving between the editor and a picker is no leave.
 *
 * Neither shows over a draft that came whole from the host, as a link's command does: there is nothing left to choose.
 */

import { type FocusEvent, useRef, useState } from 'react';
import { PLAYBOOK_GROUP_SOURCE } from '../../../chat-protocol/playbook';
import { useCanPickRecords } from '../record-picker';
import type { SlashCommandSummary, SlashCommandsProp } from '../types/component.types';
import type { PickedRecord } from '../types/context-item.types';
import { writeCommandArgument } from '../utils/command-argument';
import { type RecordCommand, useRecordCommand } from './use-record-command';

export interface ComposerPopupsInput {
  draft: string;
  /** The draft came whole from the host and nobody edited it since. */
  finished: boolean;
  slashCommands: SlashCommandsProp | undefined;
  /** What is typed after the slash, or null when no command is being typed (`useSlashSuggestions`). */
  slashPrefix: string | null;
  /** How many rows the `/` list has. */
  slashCount: number;
  /** The commands that list has shown so far. */
  listedCommands: ReadonlyMap<string, SlashCommandSummary>;
  /** Writes a new draft into the editor. */
  applyValue: (next: string) => void;
  focusEditor: () => void;
}

export interface ComposerPopups {
  composerFocused: boolean;
  /** The focus and blur handlers of the element around the editor and its popups. */
  onComposerFocus: () => void;
  onComposerBlur: (e: FocusEvent<HTMLDivElement>) => void;
  /** The `/` list shows. */
  slashOpen: boolean;
  /** Esc on the `/` list: closed until the draft is no longer `draft`. */
  dismissSlash: (draft: string) => void;
  /** The command in the draft that takes a record, and whether this host can list its records. */
  recordCommand: RecordCommand | null;
  canPickRecord: boolean;
  pickRecord: (record: PickedRecord) => void;
  /** Closed without a pick: the words searched for stay after the command, and go out as they are. */
  closeRecordPicker: (query: string) => void;
}

export function useComposerPopups({
  draft,
  finished,
  slashCommands,
  slashPrefix,
  slashCount,
  listedCommands,
  applyValue,
  focusEditor,
}: ComposerPopupsInput): ComposerPopups {
  const {
    open: recordCommand,
    dismiss: dismissRecordPicker,
    reopen: reopenRecordPicker,
  } = useRecordCommand(finished ? '' : draft, slashCommands, listedCommands);
  const [composerFocused, setComposerFocused] = useState(false);
  const composerFocusedRef = useRef(false);
  /** The draft the `/` list was closed on with Esc. */
  const [slashDismissed, setSlashDismissed] = useState<string | null>(null);
  const canPickRecord = useCanPickRecords(recordCommand?.command.recordSource);

  const onComposerFocus = () => {
    if (composerFocusedRef.current) return;
    composerFocusedRef.current = true;
    setComposerFocused(true);
    setSlashDismissed(null);
    reopenRecordPicker();
  };
  const onComposerBlur = (e: FocusEvent<HTMLDivElement>) => {
    const next = e.relatedTarget as Node | null;
    if (next && e.currentTarget.contains(next)) return;
    composerFocusedRef.current = false;
    setComposerFocused(false);
  };
  const slashOpen = composerFocused && !finished && slashPrefix !== null && slashDismissed !== draft && slashCount > 0;
  const pickRecord = (record: PickedRecord) => {
    if (!recordCommand) return;
    dismissRecordPicker();
    if (!slashCommands?.onPickRecord?.(recordCommand.command, record)) {
      // A playbook picked from its group is followed by a space: the record it works on, if any, is asked for next.
      const next = recordCommand.command.recordSource === PLAYBOOK_GROUP_SOURCE ? ' ' : '';
      applyValue(`${writeCommandArgument(recordCommand.form, recordCommand.command.id, record.value)}${next}`);
    }
    requestAnimationFrame(() => focusEditor());
  };
  const closeRecordPicker = (query: string) => {
    if (!recordCommand) return;
    dismissRecordPicker();
    if (query !== recordCommand.typed) {
      applyValue(writeCommandArgument(recordCommand.form, recordCommand.command.id, query));
    }
    requestAnimationFrame(() => focusEditor());
  };

  return {
    composerFocused,
    onComposerFocus,
    onComposerBlur,
    slashOpen,
    dismissSlash: setSlashDismissed,
    recordCommand,
    canPickRecord,
    pickRecord,
    closeRecordPicker,
  };
}
