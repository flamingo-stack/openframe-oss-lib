import { boxedPrimitivesPlugin } from './rules/boxed-primitives.js';
import { clipboardPlugin } from './rules/clipboard.js';
import { deadClassesPlugin } from './rules/dead-classes.js';
import { imageSizesPlugin } from './rules/image-sizes.js';
import { layoutVariantsPlugin } from './rules/layout-variants.js';
import { lintExceptionsPlugin } from './rules/lint-exceptions.js';
import { navigationPlugin } from './rules/navigation.js';
import { pageBackPlugin } from './rules/page-back.js';
import { popupPortalPlugin } from './rules/popup-portal.js';
import { reExportsPlugin } from './rules/re-exports.js';
import { unreadFilesPlugin } from './rules/unread-files.js';
import { webviewPerformancePlugin } from './rules/webview-performance.js';

/** The rules this config ships itself, under one `flamingo/` namespace. */
export const flamingoPlugin = {
  meta: { name: 'flamingo' },
  rules: {
    ...webviewPerformancePlugin.rules,
    ...layoutVariantsPlugin.rules,
    ...deadClassesPlugin.rules,
    ...navigationPlugin.rules,
    ...imageSizesPlugin.rules,
    ...boxedPrimitivesPlugin.rules,
    ...pageBackPlugin.rules,
    ...popupPortalPlugin.rules,
    ...reExportsPlugin.rules,
    ...clipboardPlugin.rules,
    ...lintExceptionsPlugin.rules,
    ...unreadFilesPlugin.rules,
  },
};

export default flamingoPlugin;
