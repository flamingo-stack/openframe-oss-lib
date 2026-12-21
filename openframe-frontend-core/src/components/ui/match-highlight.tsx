import type { ReactNode } from 'react';

/** Where `query` matches in `text`: at its start, else at the start of a word in it (after a space, `/` or `-`). */
function matchStart(text: string, query: string): number {
  const lower = text.toLowerCase();
  if (lower.startsWith(query)) return 0;
  const escaped = query.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return lower.search(new RegExp(`(?<=[\\s/-])${escaped}`));
}

/**
 * A search result's text with the letters typed in bold, where the text or one of its words starts with them; the rest as
 * it is. For any list filtered by what a person types (the `/` menu, a picker).
 */
export function MatchHighlight({ text, query }: { text: string; query: string }): ReactNode {
  const typed = query.trim().toLowerCase();
  const at = typed ? matchStart(text, typed) : -1;
  if (at < 0) return text;
  return (
    <>
      {text.slice(0, at)}
      <span className="font-bold text-ods-text-primary">{text.slice(at, at + typed.length)}</span>
      {text.slice(at + typed.length)}
    </>
  );
}
