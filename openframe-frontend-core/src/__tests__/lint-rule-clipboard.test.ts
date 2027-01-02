import { RuleTester } from 'oxlint/plugins-dev';
import { clipboardPlugin } from '../../oxlint-config/rules/clipboard.js';

new RuleTester().run('no-direct-clipboard-write', clipboardPlugin.rules['no-direct-clipboard-write'], {
  valid: [
    // The one writer and the hook on top of it.
    'async function onClick() { await writeClipboard(text); }',
    'function Row() { const { copy } = useCopyToClipboard(); return copy(text); }',
    // Reading is not a copy.
    'async function paste() { return navigator.clipboard.readText(); }',
    // A file manager's own "clipboard" state is not the browser's.
    'setClipboard({ fileIds, sourcePath }); state.clipboard.write = 1;',
    "document.execCommand('bold');",
  ],
  invalid: [
    { code: 'navigator.clipboard.writeText(url);', errors: [{ messageId: 'direct' }] },
    { code: 'navigator.clipboard?.writeText(id).then(done);', errors: [{ messageId: 'direct' }] },
    { code: 'window.navigator.clipboard.write([item]);', errors: [{ messageId: 'direct' }] },
    { code: "document.execCommand('copy');", errors: [{ messageId: 'direct' }] },
  ],
});
