import { RuleTester } from 'oxlint/plugins-dev';
import { lintExceptionsPlugin } from '../../oxlint-config/rules/lint-exceptions.js';

const code = (comment: string) => `const a = 1;\n${comment}\nexport { a };`;
const says = (comment: string, messageId: string) => ({ code: code(comment), errors: [{ messageId }] });

new RuleTester().run('disable-says-why', lintExceptionsPlugin.rules['disable-says-why'], {
  valid: [
    code('/* oxlint-disable no-var -- the script runs in a browser from 2009 */'),
    code('/* oxlint-disable no-var, no-eval -- the script runs in a\n * browser from 2009 */'),
    code('// oxlint-disable-next-line no-var -- the script runs in a browser from 2009'),
    // Words about such a comment are not one.
    code('// Never write oxlint-disable here.'),
  ],
  invalid: [
    says('/* oxlint-disable */', 'rule'),
    says('/* oxlint-disable -- the script runs in a browser from 2009 */', 'rule'),
    says('/* oxlint-disable flamingo/disable-says-why -- there is a good reason */', 'rule'),
    says('/* oxlint-disable no-var */', 'reason'),
    says('// oxlint-disable-next-line no-var -- needed', 'reason'),
    says('// eslint-disable-next-line no-var -- the script runs in a browser from 2009', 'tool'),
  ],
});
