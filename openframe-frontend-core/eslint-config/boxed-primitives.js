/**
 * A link is the library's boxed `Link` (`embed-shims/next-link`), never a raw
 * `<a>`: the boxed one is the host's router link where a host registered one
 * (client navigation, prefetch) and a plain anchor everywhere else, so one
 * component is right in every host. The picture half of the same rule is
 * `@next/next/no-img-element` (the boxed `Image`, `embed-shims/next-image`).
 * A form is the library's `Form` (`components/ui/form`) the same way.
 */

/** A rule against drawing `tag` raw. @returns {import('eslint').Rule.RuleModule} */
const noRaw = (tag, description, raw) => ({
  meta: { type: 'problem', docs: { description }, schema: [], messages: { raw } },
  create(context) {
    return {
      JSXOpeningElement(node) {
        if (node.name.type === 'JSXIdentifier' && node.name.name === tag) context.report({ node, messageId: 'raw' });
      },
    };
  },
});

export const boxedPrimitivesPlugin = {
  meta: { name: 'flamingo-boxed-primitives' },
  rules: {
    'no-raw-anchor': noRaw(
      'a',
      'Disallow a raw <a>: links are drawn by the boxed Link',
      'A raw `<a>` skips the host router: use the boxed `Link` (`embed-shims/next-link`), which is the ' +
        "host's own link where one is registered and a plain anchor everywhere else.",
    ),
    'no-raw-form': noRaw(
      'form',
      'Disallow a raw <form>: forms are drawn by the Form component',
      "A raw `<form>` is read by HubSpot's collected-forms script: use `Form` (`components/ui/form`), which opts out.",
    ),
  },
};
