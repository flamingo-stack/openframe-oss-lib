/**
 * A rule that is wrong about a file is switched off in that file, by a comment that names the rule and says why:
 *
 *   oxlint-disable react/refs -- the handler that reads the ref runs on click, never while rendering
 *
 * It used to be a list of paths in the config, which nobody kept: 32 of 370 entries were for files that were gone or
 * clean (2027-01-01). Here it moves with the file, and lint refuses one that nothing needs any more. A comment is also
 * the cheapest way to a green run, so the Flamingo review shows a person every new one (`lint-exception`).
 */
const DISABLE = /^\s*(oxlint|eslint)-disable(?:-next-line|-line)?(?=\s|$)([\s\S]*)$/;
/** Shorter than this says nothing about the code. */
const MIN_REASON = 15;

/** What is missing from the comment, or null. */
function missing(comment) {
  const [, tool, rest] = DISABLE.exec(comment) ?? [];
  if (!tool) return null;
  if (tool === 'eslint') return 'tool';
  const [rules, ...why] = rest.split(/\s--\s/);
  if (!rules.trim() || rules.includes('disable-says-why')) return 'rule';
  return why
    .join(' -- ')
    .replace(/[\s*]+/g, ' ')
    .trim().length < MIN_REASON
    ? 'reason'
    : null;
}

/** @type {import('@oxlint/plugins').Rule} */
const disableSaysWhy = {
  meta: {
    type: 'problem',
    docs: { description: 'Require a comment that switches a lint rule off to name the rule and say why' },
    schema: [],
    messages: {
      tool: 'The comment on line {{line}} does nothing: lint is Oxlint. Write `oxlint-disable <rule> -- <why>`, or fix it.',
      rule: 'The comment on line {{line}} switches off every rule. Name the one that is wrong: `oxlint-disable <rule> -- <why>`.',
      reason:
        'The comment on line {{line}} gives no reason. Say why the rule is wrong here: `oxlint-disable <rule> -- <why>`.',
    },
  },
  create(context) {
    return {
      Program() {
        for (const comment of context.sourceCode.getAllComments()) {
          const messageId = missing(comment.value);
          if (!messageId) continue;
          // Reported at the file's first character, the one place such a comment never covers.
          const start = { line: 1, column: 0 };
          context.report({ loc: { start, end: start }, messageId, data: { line: comment.loc.start.line } });
        }
      },
    };
  },
};

export const lintExceptionsPlugin = {
  meta: { name: 'flamingo-lint-exceptions' },
  rules: { 'disable-says-why': disableSaysWhy },
};
