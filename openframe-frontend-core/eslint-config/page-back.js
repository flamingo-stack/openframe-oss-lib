/**
 * A page says where it sits with its breadcrumbs (`breadcrumbs` on `PageLayout`, `PageTrail`), never with a back
 * button (CU-17tkuw6hyv9): one row of links, one rule for what a click does (`crumbClick`). `StepBackButton` is for a
 * step INSIDE a window (a booking's form to its calendar, a record in a drawer to its list), which has no address; the
 * files that hold such a step turn this rule off by name in the repository's own config, with the reason.
 */

const LEFT_ICON = /^(?:Chevron|Arrow)(?:\d+)?(?:Left|Back)(?:Icon)?$/;
/** What such a control says: "Back", "Back to list", or the list it returns to ("All roles"). */
const BACK_WORDS = /^\s*(?:(?:back|go back)(?:\s+to\b.*)?|all\s+\S.*)\s*$/i;

const nameOf = opening => (opening.name.type === 'JSXIdentifier' ? opening.name.name : null);

/** Every JSX element inside a node, itself included, down through its children and the props that hold elements. */
function* elementsIn(node) {
  if (!node) return;
  if (node.type === 'JSXExpressionContainer') yield* elementsIn(node.expression);
  if (node.type !== 'JSXElement' && node.type !== 'JSXFragment') return;
  yield node;
  for (const child of node.children) yield* elementsIn(child);
  for (const attribute of node.openingElement?.attributes ?? []) {
    if (attribute.type === 'JSXAttribute') yield* elementsIn(attribute.value);
  }
}

const saysBack = node =>
  [...elementsIn(node)].some(element =>
    element.children.some(
      child =>
        (child.type === 'JSXText' && BACK_WORDS.test(child.value)) ||
        (child.type === 'JSXExpressionContainer' &&
          child.expression.type === 'Literal' &&
          BACK_WORDS.test(String(child.expression.value))),
    ),
  );

const pointsLeft = node =>
  [...elementsIn(node)].some(
    element => element.type === 'JSXElement' && LEFT_ICON.test(nameOf(element.openingElement) ?? ''),
  );

/** @type {import('eslint').Rule.RuleModule} */
const noPageBack = {
  meta: {
    type: 'problem',
    docs: { description: 'Disallow a back button on a page: a page has breadcrumbs' },
    schema: [],
    messages: {
      prop: 'A page has no `backButton`: name the levels above it with `breadcrumbs` (`PageLayout`, `PageTrail`).',
      step:
        '`StepBackButton` is for a step inside a window, never for a page: a page names the levels above it with ' +
        '`breadcrumbs`. For a real step, add this file to the named block that turns the rule off, with the reason.',
      handmade:
        'A hand-made back button: a page names the levels above it with `breadcrumbs` (`PageLayout`, `PageTrail`); a ' +
        'step inside a window uses `StepBackButton`.',
    },
  },
  create(context) {
    return {
      JSXAttribute(node) {
        if (node.name.type === 'JSXIdentifier' && node.name.name === 'backButton') {
          context.report({ node, messageId: 'prop' });
        }
      },
      ImportSpecifier(node) {
        if (node.imported.name === 'StepBackButton') context.report({ node, messageId: 'step' });
      },
      JSXElement(node) {
        const name = nameOf(node.openingElement);
        if (!name || !/^(?:a|button|Link|Button|[A-Z]\w*(?:Link|Button))$/.test(name)) return;
        if (pointsLeft(node) && saysBack(node)) context.report({ node: node.openingElement, messageId: 'handmade' });
      },
    };
  },
};

export const pageBackPlugin = {
  meta: { name: 'flamingo-page-back' },
  rules: { 'no-page-back': noPageBack },
};
