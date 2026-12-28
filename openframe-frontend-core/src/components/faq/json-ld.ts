/**
 * Pure FAQ JSON-LD builder. No React, no client-only deps — safe to import from
 * Server Components via the `./components/faq` subpath export. (Do NOT import
 * through the root `./components` barrel — that barrel is `"use client"` and
 * dragging it into a Server Component would force the client graph into the
 * server.)
 *
 * The hub used to harcode `name`/`description` here for OpenMSP; in the lib we
 * accept overrides so every embedder can supply its own platform branding.
 */
import type { Faq } from '../../types/faq';
import { markdownToPlainText } from '../../utils/markdown-to-plain';

export interface FaqSchemaOptions {
  name?: string;
  description?: string;
  url?: string;
}

/** The FAQ's title: on a page's own block, on the standalone FAQ page and as the FAQPage schema's name. */
export const FAQ_TITLE = 'Frequently asked questions';
const DEFAULT_DESCRIPTION = 'Answers to common questions.';

export function baseFaqSchema(opts: FaqSchemaOptions = {}) {
  return {
    '@context': 'https://schema.org',
    '@type': 'FAQPage',
    name: opts.name ?? FAQ_TITLE,
    description: opts.description ?? DEFAULT_DESCRIPTION,
    ...(opts.url ? { url: opts.url } : {}),
  } as const;
}

export function buildFaqJsonLdFromFaqs(faqs: Faq[], opts: FaqSchemaOptions = {}) {
  return {
    ...baseFaqSchema(opts),
    mainEntity: faqs.map(faq => ({
      '@type': 'Question',
      name: faq.question,
      acceptedAnswer: {
        '@type': 'Answer',
        // An answer is markdown; the schema states the text a reader sees.
        text: markdownToPlainText(faq.answer),
      },
    })),
  } as const;
}
