import { type ComponentProps, useMemo } from 'react';

import type { ChatPart } from '../../../chat-protocol/chat-message';
import { linkedNamesInParts } from '../../../chat-protocol/record-link';
import { type LinkedName, remarkLinkRepeatedNames } from '../../ui/markdown/link-repeated-names';
import type { SimpleMarkdownRenderer } from '../../ui/markdown/simple-markdown-renderer';

type RemarkPlugins = ComponentProps<typeof SimpleMarkdownRenderer>['additionalRemarkPlugins'];

/**
 * What makes a name an answer links once a link everywhere it stands. Its identity changes only when the answer links
 * another name, so the blocks of a streamed answer that are already drawn stay as they are between two links.
 */
export function useLinkRepeatedNames(parts: readonly ChatPart[], isAnswer: boolean): RemarkPlugins {
  const names = useMemo(() => JSON.stringify(isAnswer ? linkedNamesInParts(parts) : []), [parts, isAnswer]);
  return useMemo(() => {
    const linked: LinkedName[] = JSON.parse(names);
    return linked.length > 0 ? [[remarkLinkRepeatedNames, { names: linked }]] : undefined;
  }, [names]);
}
