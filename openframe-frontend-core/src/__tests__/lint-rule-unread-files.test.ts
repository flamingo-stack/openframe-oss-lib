import { RuleTester } from 'oxlint/plugins-dev';
import { unreadFilesPlugin } from '../../oxlint-config/rules/unread-files.js';

const errors = [{ messageId: 'unread' }];

new RuleTester().run('no-unread-file', unreadFilesPlugin.rules['no-unread-file'], {
  valid: [
    "import { admin } from './admin';",
    "import { min } from './min';",
    "import { a } from './minutes';",
    // A package's own build is not ours to rename.
    "import chart from 'chart.js/dist/chart.min.js';",
    'export const min = 1;',
  ],
  invalid: [
    { code: "import { useCustomersMin } from '../hooks/use-customers-min';", errors },
    { code: "import { a } from '@/lib/totals_min.ts';", errors },
    { code: "export { a } from './totals.min';", errors },
    { code: "export * from './totals-min.js';", errors },
    { code: "const a = import('./totals-min');", errors },
  ],
});
