/**
 * The PostCSS plugin that hands a page's base styles to `RouteStyles`, so they are written into the page once.
 *
 *   // postcss.config.mjs
 *   plugins: { tailwindcss: {}, '<package>/next-styles/postcss': {} }
 *
 * WHY. Next's `inlineCss` (`withInlineStyles`) writes the stylesheet the root layout imports into the page three
 * times: a `<style>` in the HTML and two copies in the page's data (the RSC payload), because the tag is an element
 * of the server tree. Under `next-styles build` that sheet still holds the base (fonts, design tokens, preflight, the
 * design system's own rules): 45 KB on flamingo.run, 135 KB of every page's HTML (CU-17tkuw6bu86). The route rules
 * never had this problem: `RouteStyles` writes them into the HTML only.
 *
 * WHAT. With this plugin in the app's PostCSS config, a `next-styles build` compiles the root stylesheet (the build's
 * `--input`, `app/globals.css`) to nothing for Next, and the route step builds its base itself (everything before the
 * utilities mark, its fonts and images copied under `/_next/static/next-styles/assets/`): `RouteStyles` writes it
 * once, ahead of the route's rules, and the complete sheet carries it for a page the server did not draw. The plugin
 * is the app's one switch: without it nothing changes. Anywhere else (`next dev`, any other build, the route step's
 * own builds, which leave it out) it does nothing.
 */
const { resolve, sep } = require('node:path');

/** The plugin's name: the route step finds the app's opt-in by it, and leaves it out of its own builds. */
const PLUGIN_NAME = 'next-styles-base';

/** The root stylesheet of the running `next-styles build` (its `--input`), relative to the app, or null. */
function buildInput(env = process.env) {
  if (env.NEXT_STYLES !== 'routes') return null;
  try {
    const input = JSON.parse(env.NEXT_STYLES_OPTIONS || '{}').input;
    return typeof input === 'string' && input ? input : null;
  } catch {
    return null;
  }
}

/**
 * Whether `file` (as the bundler names it: absolute, or relative to the app) is the build's root stylesheet. Compared
 * by its path from the app's root, so a bundler's own prefix in front of it does not matter.
 */
function isBuildInput(file, input, root = process.cwd()) {
  if (!file || !input) return false;
  const want = resolve(root, input).split(sep).join('/');
  const have = String(file).split(sep).join('/');
  const relativeInput = input.replace(/^\.\//, '').split(sep).join('/');
  return have === want || have.endsWith(`/${relativeInput}`) || have === relativeInput;
}

function nextStylesBase() {
  return {
    postcssPlugin: PLUGIN_NAME,
    Once(root) {
      const input = buildInput();
      if (!input || !isBuildInput(root.source?.input?.file, input)) return;
      // Nothing for Next to write three times: `RouteStyles` writes this sheet's base once, and the route sheets
      // carry everything after the utilities mark.
      root.removeAll();
    },
  };
}
nextStylesBase.postcss = true;

module.exports = nextStylesBase;
module.exports.PLUGIN_NAME = PLUGIN_NAME;
module.exports.buildInput = buildInput;
module.exports.isBuildInput = isBuildInput;
