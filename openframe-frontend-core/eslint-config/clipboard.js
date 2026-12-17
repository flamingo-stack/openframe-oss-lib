/**
 * Every copy goes through THE clipboard writer: `writeClipboard` or the `useCopyToClipboard` hook
 * (`@flamingo-stack/openframe-frontend-core`, `utils/clipboard.ts`). A direct `navigator.clipboard.write` /
 * `writeText`, or `document.execCommand('copy')`, skips what the writer does for every caller: a value still being read
 * handed over inside the click, the value's own error before the browser's, one wording of success and failure.
 * Reading the clipboard (`readText`, a paste) is not a copy and stays allowed.
 */

const WRITES = new Set(['write', 'writeText']);
const COPY_COMMANDS = new Set(['copy', 'cut']);

const nameOf = node => (node?.type === 'Identifier' ? node.name : node?.type === 'Literal' ? node.value : null);

/** `navigator.clipboard` or `window.navigator.clipboard` (optional chaining included). */
const isClipboard = node => {
  if (node?.type === 'ChainExpression') return isClipboard(node.expression);
  if (node?.type !== 'MemberExpression' || nameOf(node.property) !== 'clipboard') return false;
  const owner = node.object?.type === 'ChainExpression' ? node.object.expression : node.object;
  if (owner?.type === 'Identifier') return owner.name === 'navigator';
  return owner?.type === 'MemberExpression' && nameOf(owner.property) === 'navigator';
};

/** @type {import('eslint').Rule.RuleModule} */
const noDirectClipboardWrite = {
  meta: {
    type: 'problem',
    docs: { description: 'Copy through the one clipboard writer' },
    schema: [],
    messages: {
      direct:
        'Copy through `useCopyToClipboard` (or `writeClipboard` outside a component) from ' +
        '@flamingo-stack/openframe-frontend-core, never `{{what}}` directly.',
    },
  },
  create(context) {
    return {
      MemberExpression(node) {
        if (WRITES.has(nameOf(node.property)) && isClipboard(node.object)) {
          context.report({ node, messageId: 'direct', data: { what: `navigator.clipboard.${nameOf(node.property)}` } });
        }
      },
      CallExpression(node) {
        const callee = node.callee;
        if (callee?.type !== 'MemberExpression' || nameOf(callee.property) !== 'execCommand') return;
        if (COPY_COMMANDS.has(nameOf(node.arguments[0]))) {
          context.report({
            node,
            messageId: 'direct',
            data: { what: `document.execCommand('${nameOf(node.arguments[0])}')` },
          });
        }
      },
    };
  },
};

export const clipboardPlugin = {
  meta: { name: 'flamingo-clipboard' },
  rules: { 'no-direct-clipboard-write': noDirectClipboardWrite },
};
