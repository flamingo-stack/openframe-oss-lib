import { type ReactNode, isValidElement, useEffect, useMemo, useState } from 'react';

import type { ChatPart, ChatSourcePart } from '../../../chat-protocol/chat-message';
import {
  normalizeRecordUri,
  parseRecordHref,
  recordHref,
  recordLinksInParts,
} from '../../../chat-protocol/record-link';
import { useChatHostExtensions } from '../chat-host-extensions';
import type { ChatRef } from '../chat-ref.types';
import { BlockCard, type BlockCardProps } from '../entity-cards/block-card';
import { chatCardLabel } from '../entity-cards/dispatch';
import { sourceRowInputOf, sourceTitleOf } from '../utils/cited-sources';

export interface MessageRecordCard {
  key: string;
  node: ReactNode;
}

interface CachedCard {
  render: (ref: ChatRef) => ReactNode;
  source: ChatSourcePart | undefined;
  label: string;
  node: ReactNode;
}

interface RecordCardsOptions {
  /** The parts the message draws. */
  parts: readonly ChatPart[];
  /** Its source parts. */
  sources: readonly ChatSourcePart[];
  /** A person's message draws no cards. */
  isHuman: boolean;
  renderEntityCard: ((ref: ChatRef) => ReactNode) | undefined;
}

/**
 * The answer's record cards, by part: each `data-record-cards` part (the model's `show_records` call, checked by the
 * server) is drawn where it sits in the message, between the text before and after the call, the way a tool's
 * widget sits in a reply. Never read out of the text: a record the text names is a chip there. A card takes its
 * title and url from the message's own source part with the same URI, else the name the text gives the record, and
 * loads the rest itself.
 *
 * Each card's node is kept across renders (same URI, same render function, same source part) so a card does not
 * remount, re-fetch or close its open menu on every streamed token. A type the host draws a card for
 * (`ChatHostExtensions.recordCard`) gets the host's card and its render function.
 */
export function useRecordCards({
  parts,
  sources,
  isHuman,
  renderEntityCard,
}: RecordCardsOptions): ReadonlyMap<number, MessageRecordCard[]> {
  // The host's card for a record type only it knows (an audit event): drawn in place of the lib's, which has none.
  const { recordCard: hostRecordCard } = useChatHostExtensions();
  /** The message's own source parts, by URI: what gives a card its title and link before its row loads. */
  const sourceByUri = useMemo(() => {
    const byUri = new Map<string, ChatSourcePart>();
    for (const source of sources) byUri.set(normalizeRecordUri(source.sourceId) ?? source.sourceId, source);
    return byUri;
  }, [sources]);

  const [recordCardCache] = useState(() => new Map<string, CachedCard>());
  const recordCards = useMemo(() => {
    const byPart = new Map<number, MessageRecordCard[]>();
    const skipCards = (!renderEntityCard && !hostRecordCard) || isHuman;
    if (skipCards) return byPart;
    if (!parts.some(part => part.type === 'data-record-cards')) return byPart;
    const names = new Map(recordLinksInParts(parts).map(record => [recordHref(record.type, record.id), record.label]));
    const cache = recordCardCache;
    // One card per record in a message, where it first shows: every wire and stored row can name a record again.
    const shown = new Set<string>();
    function cardFor(uri: string): MessageRecordCard[] {
      const record = parseRecordHref(uri);
      if (!record) return [];
      // The host's card for a type it knows; else the lib's. A type neither draws a card for (a device, a script)
      // stays a chip in the text.
      const render = hostRecordCard?.handles(record.type)
        ? hostRecordCard.render
        : record.type === 'video' || chatCardLabel(record.type)
          ? renderEntityCard
          : undefined;
      if (!render) return [];
      const key = recordHref(record.type, record.id);
      if (shown.has(key)) return [];
      shown.add(key);
      const source = sourceByUri.get(key);
      const label = names.get(key) ?? '';
      let entry = cache.get(key);
      const needsRender = !entry || entry.render !== render || entry.source !== source || entry.label !== label;
      if (needsRender) {
        const row = source ? sourceRowInputOf(source) : null;
        const cardRef: ChatRef = {
          type: record.type,
          id: record.id,
          title: source ? sourceTitleOf(source) : label,
          url: row?.externalUrl ?? null,
        };
        const rendered = render(cardRef);
        // A block card (a video) draws its block here.
        const node =
          isValidElement(rendered) && rendered.type === BlockCard
            ? (rendered.props as BlockCardProps).children
            : rendered;
        entry = { render, source, label, node };
        cache.set(key, entry);
      }
      return entry?.node == null ? [] : [{ key, node: entry.node }];
    }
    function collectCards(part: ChatPart, index: number): void {
      if (part.type !== 'data-record-cards') return;
      const cards = part.data.records.flatMap(cardFor);
      if (cards.length > 0) byPart.set(index, cards);
    }
    parts.forEach(collectCards);
    return byPart;
  }, [renderEntityCard, hostRecordCard, isHuman, parts, sourceByUri, recordCardCache]);

  useEffect(() => {
    const cache = recordCardCache;
    const shown = new Set([...recordCards.values()].flat().map(card => card.key));
    for (const key of [...cache.keys()]) if (!shown.has(key)) cache.delete(key);
  }, [recordCards, recordCardCache]);

  return recordCards;
}
