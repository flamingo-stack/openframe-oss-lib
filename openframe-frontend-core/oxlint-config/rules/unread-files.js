/**
 * Oxlint takes a file named `…-min`, `…_min` or `….min` for minified code and never reads it, with no setting to change
 * that. A source file of ours with such a name is a file nobody checks, and nothing says so: this rule says it where the
 * file is imported.
 */
const NEVER_READ = /^(?:\.|@\/|~\/).*[-_.]min(?:\.[cm]?[jt]sx?)?$/;

/** @type {import('@oxlint/plugins').Rule} */
const noUnreadFile = {
  meta: {
    type: 'problem',
    docs: { description: 'Disallow importing a file whose name makes Oxlint skip it' },
    schema: [],
    messages: {
      unread: 'Lint never reads "{{file}}": a name that ends in "min" is taken for minified code. Rename the file.',
    },
  },
  create(context) {
    const check = ({ source }) => {
      if (typeof source?.value !== 'string' || !NEVER_READ.test(source.value)) return;
      context.report({ node: source, messageId: 'unread', data: { file: source.value } });
    };
    return {
      ImportDeclaration: check,
      ImportExpression: check,
      ExportNamedDeclaration: check,
      ExportAllDeclaration: check,
    };
  },
};

export const unreadFilesPlugin = { meta: { name: 'flamingo-unread-files' }, rules: { 'no-unread-file': noUnreadFile } };
