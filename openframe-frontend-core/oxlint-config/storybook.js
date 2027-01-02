import storybookPlugin from 'eslint-plugin-storybook';

import { asErrors } from './as-errors.js';

const ownRules = ({ rules = {} }) =>
  Object.fromEntries(Object.entries(rules).filter(([name]) => name.startsWith('storybook/')));

/** Storybook layer for the component library. Additive, spread after `react` or `next`. */
export const storybook = [
  ...storybookPlugin.configs['flat/recommended']
    .filter(config => config.files)
    .map(config => ({ name: config.name, files: config.files, rules: asErrors(ownRules(config)) })),

  {
    name: 'flamingo/storybook',
    files: ['**/*.stories.{js,jsx,ts,tsx}', '**/.storybook/**/*.{js,jsx,ts,tsx}'],
    rules: {
      // A story's `render` calls hooks: Storybook mounts it as a component.
      'react/rules-of-hooks': 'off',
      'typescript/no-explicit-any': 'off',
      'no-unused-vars': 'off',

      // Stories are fixtures, not shipped UI: the `<img>` in a story is a stand-in
      // for whatever the consumer will pass (a picsum placeholder, a GitHub avatar),
      // and `next/image` would need per-host `remotePatterns` for each of them.
      'nextjs/no-img-element': 'off',
    },
  },
];

export default storybook;
