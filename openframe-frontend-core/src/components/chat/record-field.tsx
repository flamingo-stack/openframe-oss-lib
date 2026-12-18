'use client';

/**
 * A record asked for in a playbook's form, in the field every OpenFrame form picks a customer or a device with
 * ({@link Autocomplete}): searched as it is typed, one or several. The records come from the same lists the `@` picker
 * draws ({@link useRecordItems}); here each list hands its items to the field instead of drawing rows.
 */

import { useCallback, useContext, useMemo, useState } from 'react';
import { openFrameRecordKindOf } from '../../chat-protocol/openframe-record-types';
import type { ChatPlaybookOption } from '../../chat-protocol/playbook';
import { useDebounce } from '../../hooks/ui/use-debounce';
import { CheckIcon } from '../icons-v2-generated/signs-and-symbols/check-icon';
import { Autocomplete, type AutocompleteOption } from '../ui/autocomplete';
import { LOADING_NOOP } from '../ui/loading-scope';
import { TruncateText } from '../ui/truncate-text';
import { ContextErrorBoundary, ContextItemsPresenterContext } from './context-items-list';
import { ContextItems, RECORD_SEARCH_DEBOUNCE_MS } from './context-items-search';
import type { RecordItemsOf } from './hub-record-items';
import { type ItemsPage, presentToField, TakeItemsContext } from './record-field-presenter';
import { RecordListFailed } from './record-list-failed';
import { RecordPickerHostContext, useRecordItems } from './record-picker';

/** Records read per search, as the dashboard's own customer and device fields read them. */
const FIELD_PAGE_SIZE = 50;
const NONE_SELECTED: Set<string> = new Set();

interface Answer extends ItemsPage {
  /** The words it answers. */
  query: string;
  failed?: boolean;
}

const optionOf = ({ value, label }: ChatPlaybookOption) => ({ value, label });

const sameItems = (a: ItemsPage['items'], b: ItemsPage['items']) =>
  a.length === b.length &&
  a.every((item, i) => item.id === b[i].id && item.label === b[i].label && item.description === b[i].description);

export interface RecordFieldProps extends RecordItemsOf {
  label: string;
  value: readonly ChatPlaybookOption[];
  /** Several may be picked. */
  many?: boolean;
  disabled?: boolean;
  onChange: (next: readonly ChatPlaybookOption[]) => void;
}

export function RecordField({ label, value, many = false, disabled, onChange, ...asked }: RecordFieldProps) {
  const host = useContext(RecordPickerHostContext);
  const { type, renderItems, pickedOf } = useRecordItems(asked);
  const [typed, setTyped] = useState('');
  const query = useDebounce(typed.trim(), RECORD_SEARCH_DEBOUNCE_MS);
  const [answer, setAnswer] = useState<Answer | null>(null);

  const take = useCallback(
    (page: ItemsPage) =>
      setAnswer(held =>
        held && !held.failed && held.query === query && sameItems(held.items, page.items) ? held : { ...page, query },
      ),
    [query],
  );
  const fail = useCallback(() => setAnswer({ query, items: [], failed: true }), [query]);

  const options = useMemo<AutocompleteOption[]>(
    () =>
      (answer?.items ?? []).map(item => ({
        ...optionOf(pickedOf(item)),
        description: item.description,
        icon: answer?.iconOf?.(item),
      })),
    [answer, pickedOf],
  );
  const picked = useMemo(() => value.map(optionOf), [value]);
  const changed = (next: readonly string[]) =>
    onChange(
      next.flatMap(wanted => {
        const found = [...value, ...options].find(option => option.value === wanted);
        return found ? [optionOf(found)] : [];
      }),
    );

  const field = {
    label,
    options,
    selectedOptions: picked,
    onSearchChange: setTyped,
    placeholder: 'Choose',
    loading: !disabled && (typed.trim() !== query || answer?.query !== query),
    error: answer?.failed ? 'The list could not be read. Type again to retry.' : undefined,
    noOptionsText: 'Nothing found',
    renderOption: answer?.iconOf ? pictureRow : undefined,
    disabled,
  };
  return (
    <>
      {many ? (
        <Autocomplete
          {...field}
          multiple
          value={value.map(option => option.value)}
          onChange={changed}
          maxItems={openFrameRecordKindOf(asked.source) ? host?.maxItems : undefined}
        />
      ) : (
        <Autocomplete
          {...field}
          value={value[0]?.value ?? null}
          onChange={next => changed(next === null ? [] : [next])}
        />
      )}
      {!disabled && (
        <ContextItemsPresenterContext.Provider value={presentToField}>
          <TakeItemsContext.Provider value={take}>
            <ContextErrorBoundary resetKey={query} fallback={<RecordListFailed onFailed={fail} />}>
              {/* Read here, drawn by the field: nothing of the list itself is shown. */}
              <div hidden>
                <ContextItems
                  renderItems={renderItems}
                  args={{
                    type,
                    query,
                    selectedKeys: NONE_SELECTED,
                    onToggle: LOADING_NOOP,
                    atLimit: false,
                    pageSize: FIELD_PAGE_SIZE,
                  }}
                />
              </div>
            </ContextErrorBoundary>
          </TakeItemsContext.Provider>
        </ContextItemsPresenterContext.Provider>
      )}
    </>
  );
}

/** A record with a picture, as the dashboard's customer and assignee fields draw one. */
function pictureRow({ label, icon }: AutocompleteOption, isSelected: boolean) {
  return (
    <div className="flex w-full min-w-0 items-center justify-between gap-[var(--spacing-system-xs)]">
      <div className="flex min-w-0 items-center gap-[var(--spacing-system-xs)]">
        {icon}
        <TruncateText className="text-inherit">{label}</TruncateText>
      </div>
      {isSelected && <CheckIcon className="text-ods-accent" size={20} />}
    </div>
  );
}
