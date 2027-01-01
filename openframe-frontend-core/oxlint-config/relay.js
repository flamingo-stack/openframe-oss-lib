import relayPlugin from 'eslint-plugin-relay';

import { asErrors } from './as-errors.js';

/**
 * Relay layer. Spread it after `next` or `react`, it is additive only.
 *
 * `graphql-syntax` duplicates what relay-compiler already validates at build time. The rules that earn this plugin its
 * place are the three below, which correlate a `graphql` tagged template with how the component consumes it.
 */
export const relay = [
  {
    name: 'flamingo/relay',
    files: ['**/*.{js,jsx,ts,tsx}'],
    rules: {
      ...asErrors(relayPlugin.configs['ts-recommended'].rules),

      // Promoted from the plugin's own `warn`: an over-fetched field is a real
      // payload cost, and a fragment spread that lives away from its consumer
      // is how Relay codebases rot.
      'relay/unused-fields': 'error',
      'relay/must-colocate-fragment-spreads': 'error',
      'relay/hook-required-argument': 'error',
    },
  },
];

export default relay;
