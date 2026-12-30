import { useEffect, useState } from 'react';

import type { ChatMessage } from '../../../chat-protocol/chat-message';
import { lastDrawnPart } from '../utils/turn-drawing';

/** How long text may stand still before the thread says the turn is still at work: words arrive several times a second. */
const STANDING_MS = 800;

/** The text a turn ends on, as it is now: it changes with every word. Null when the turn ends on anything else. */
function writtenSoFar(message: ChatMessage | undefined): string | null {
  const last = message && lastDrawnPart(message.parts);
  return last?.type === 'text' ? `${message?.id}:${message?.parts.indexOf(last)}:${last.text.length}` : null;
}

/**
 * Whether the text a turn is writing has stopped growing while the turn goes on: the assistant wrote a sentence and is
 * preparing what comes next, which nothing else on the page says.
 */
export function useTextStands(message: ChatMessage | undefined, isTyping: boolean): boolean {
  const written = isTyping ? writtenSoFar(message) : null;
  const [standing, setStanding] = useState<string | null>(null);
  useEffect(() => {
    if (written === null) return undefined;
    const timer = setTimeout(() => setStanding(written), STANDING_MS);
    return () => clearTimeout(timer);
  }, [written]);
  return written !== null && standing === written;
}
