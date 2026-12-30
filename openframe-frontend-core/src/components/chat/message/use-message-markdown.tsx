import React, { type ComponentProps, type ReactNode, useMemo } from 'react';

import { parseCitationHref } from '../../../chat-protocol/citations';
import { parseRecordHref } from '../../../chat-protocol/record-link';
import Link from '../../../embed-shims/next-link';
import type { MdRenderProps } from '../../ui/markdown/base-components';
import type { SimpleMarkdownRenderer } from '../../ui/markdown/simple-markdown-renderer';
import { ChatMarkdownLink } from '../chat-markdown-link';
import { CitationChip } from '../citation-chip';
import { RecordChip } from '../entity-cards/record-chip';
import { MessageRecordLinkProvider } from '../record-actions';
import type { ChatMessageEnhancedProps } from '../types';

/** The plain text of a link's children (its name), as markdown hands them to the `<a>` override. */
function textOf(node: ReactNode): string {
  const isText = typeof node === 'string' || typeof node === 'number';
  if (isText) return String(node);
  if (Array.isArray(node)) return node.map(textOf).join('');
  if (React.isValidElement<{ children?: ReactNode }>(node)) return textOf(node.props.children);
  return '';
}

/** How a message's markdown draws its links: a citation, a record, a place on the site. */
export function useMessageMarkdown({
  renderRecordChip,
  NavLinkAnchor,
}: Pick<ChatMessageEnhancedProps, 'renderRecordChip' | 'NavLinkAnchor'>): ComponentProps<
  typeof SimpleMarkdownRenderer
>['componentOverrides'] {
  return useMemo(() => {
    return {
      // Override `<a>`: a record link becomes its chip; every other link goes through the host's navigation. The answer's
      // own `target` and `rel` are dropped: which tab opens, and that it cannot reach back, is never the answer's to say.
      // `node` (react-markdown's own) is dropped so it never reaches the DOM.
      a: ({
        node: _node,
        href,
        children,
        className: linkClassName,
        target: _target,
        rel: _rel,
        ...rest
      }: MdRenderProps<'a'>) => {
        // A citation's chip (`[3](#citation-3)`, written into a render-only copy of the text). Before the
        // anchor-only branch below, which would take it for a place on the page.
        const citationNumber = parseCitationHref(href);
        if (citationNumber !== null) return <CitationChip number={citationNumber} />;
        // A record link (`[Patch script](record://script/<id>)`, `chat-protocol/record-link.ts`): the chip, inside
        // the sentence, showing the link's own text. The host draws its own chip for the type where it has one
        // (`renderRecordChip`, given the name); otherwise the lib's, which opens the record where its card does.
        const record = parseRecordHref(href);
        if (record) {
          const label = textOf(children) || record.id;
          const hosted = renderRecordChip?.({ type: record.type, id: record.id, label });
          // In an answer, so the chip (the host's `RecordChip` or the lib's) offers the record's menu.
          return (
            <MessageRecordLinkProvider>
              {hosted ?? <RecordChip type={record.type} id={record.id} label={label} />}
            </MessageRecordLinkProvider>
          );
        }
        // The host's `NavLinkAnchor` draws the link (the lib's
        // `NavLinkAnchorViaRuntime`, or a host anchor over the same
        // `useNavLinkViaRuntime`), so every clickable surface (source chips,
        // inline cards, search rows, markdown links) follows the one
        // navigation decision (`navLinkTarget`) and executor.
        //
        // Anchor-only links (`#section`) bypass NavLinkAnchor — the
        // host's router would treat them as navigation, but the user
        // wants the browser's native scroll-to-anchor behavior.
        //
        // When the host has NOT supplied `NavLinkAnchor` (e.g. the
        // flamingo hero-demo with mock content), fall back to a plain
        // `<a href>`.
        const useHostNavigation = typeof href === 'string' && NavLinkAnchor && !href.startsWith('#');
        if (useHostNavigation) {
          return (
            <ChatMarkdownLink anchor={NavLinkAnchor} href={href} className={linkClassName} {...rest}>
              {children}
            </ChatMarkdownLink>
          );
        }
        return (
          <Link href={href} className={linkClassName} {...rest}>
            {children}
          </Link>
        );
      },
    };
    // DEPS ARE DELIBERATELY MINIMAL: both are host-stable identities (enforced by the message's `memo` comparator), so
    // the overrides keep one identity across a streaming turn and the markdown engine's block memoization holds. A
    // citation chip reads its message from context for this reason.
  }, [renderRecordChip, NavLinkAnchor]);
}
