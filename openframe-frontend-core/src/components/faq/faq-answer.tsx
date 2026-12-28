'use client';

import { createElement, lazy, useEffect, useRef, useState, type ComponentType } from 'react';
import type { BodyMarkdownProps } from '../body-markdown';

/** Any character or line start markdown (raw HTML and bare links included) may read as formatting. */
const MAY_BE_MARKDOWN = /[\\`*_~[\]<>|&\n@]|:\/\/|www\.|^\s*(?:[-+=#]|\d+[.)])/i;

const loadRenderer = () => import('../body-markdown').then(module => ({ default: module.BodyMarkdown }));
const ServerDrawn = lazy(loadRenderer);

const KEEP_MARKUP = { __html: '' };
/** What a formatted answer reads as when the renderer cannot be fetched: its own text. */
const AsTyped = ({ content }: BodyMarkdownProps) => <>{content}</>;

/**
 * One FAQ answer. Most are plain text and are drawn as it, so a page of them never loads the markdown renderer
 * (about 115 KB compressed). A formatted one follows the on-demand icons (`chat/utils/icon-loading.tsx`): the server
 * draws it in full, with no boundary of its own, so its links are in the page's HTML; the browser keeps that markup
 * and loads nothing; an answer first drawn in the browser loads the renderer.
 */
export function FaqAnswer({ answer }: { answer: string }) {
  return MAY_BE_MARKDOWN.test(answer) ? <FormattedAnswer key={answer} answer={answer} /> : <>{answer}</>;
}

function FormattedAnswer({ answer }: { answer: string }) {
  const [renderer, setRenderer] = useState<ComponentType<BodyMarkdownProps> | null>(null);
  const node = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (node.current?.hasChildNodes()) return undefined;
    let mounted = true;
    loadRenderer().then(
      module => mounted && setRenderer(() => module.default),
      () => mounted && setRenderer(() => AsTyped),
    );
    return () => {
      mounted = false;
    };
  }, []);
  if (typeof window === 'undefined') return <ServerDrawn content={answer} size="note" />;
  if (renderer) return createElement(renderer, { content: answer, size: 'note' });
  return <div ref={node} suppressHydrationWarning dangerouslySetInnerHTML={KEEP_MARKUP} />;
}
