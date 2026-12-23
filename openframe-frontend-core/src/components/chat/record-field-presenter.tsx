'use client';

/**
 * How a playbook form's field (`RecordField`) takes the items of a host's list: the list's presenter
 * (`ContextItemsPresenterContext`) hands what it read to the field, which draws them in its own control.
 */

import { createContext, type ReactNode, useContext, useEffect } from 'react';
import { useLoadingScope } from '../ui/loading-scope';
import type { ContextItemsListProps } from './context-items-list';
import type { ChatContextItem } from './types/context-item.types';

/** The items a list read, as this field takes them. */
export interface ItemsPage {
  items: readonly ChatContextItem[];
  iconOf?: (item: ChatContextItem) => ReactNode;
}

/** Where the field's presenter hands what its list read. */
export const TakeItemsContext = createContext<((page: ItemsPage) => void) | null>(null);

/** The field's presenter of a host's list: its items go to the field's own control, so it draws nothing itself. */
function ItemsToField({ items, iconOf }: ContextItemsListProps) {
  const take = useContext(TakeItemsContext);
  const loading = useLoadingScope();
  useEffect(() => {
    if (!loading) take?.({ items, iconOf });
  }, [take, loading, items, iconOf]);
  return null;
}

export const presentToField = (props: ContextItemsListProps) => <ItemsToField {...props} />;
