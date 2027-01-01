/**
 * No inline suppression (lint-spec §3.1): an agent whose cheapest path to a green run is a comment takes it every time.
 * A finding is fixed, or carried by a named block of the lint config that states its reason.
 *
 * `defineLint` makes `eslint-disable` comments inert. Oxlint's own cannot be switched off, so each one is an error here.
 */
const DISABLE = /^\s*(?:oxlint|eslint)-disable/;

/** @type {import('@oxlint/plugins').Rule} */
const noInlineDisable = {
  meta: {
    type: 'problem',
    docs: { description: 'Disallow comments that switch a lint rule off' },
    schema: [],
    messages: {
      inline:
        'The comment on line {{line}} switches a rule off. Fix the finding, or carry it in a named block of the lint ' +
        'config that says why.',
    },
  },
  create(context) {
    return {
      Program() {
        for (const comment of context.sourceCode.getAllComments()) {
          if (!DISABLE.test(comment.value)) continue;
          // Reported at the file's first character, the one place such a comment never covers.
          const start = { line: 1, column: 0 };
          context.report({ loc: { start, end: start }, messageId: 'inline', data: { line: comment.loc.start.line } });
        }
      },
    };
  },
};

export const inlineDisablesPlugin = {
  meta: { name: 'flamingo-inline-disables' },
  rules: { 'no-inline-disable': noInlineDisable },
};
