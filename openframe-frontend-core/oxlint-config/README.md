# Shared lint config

One rule set for every Flamingo frontend, run by [Oxlint](https://oxc.rs/docs/guide/usage/linter). Each repo adds only what
is its own. Plain ESM, shipped as source: tsup never touches this directory.

It was ESLint until 2026-12-31. The same rules, measured on the day of the change:

| Repo | ESLint | Oxlint |
|---|---|---|
| this library, rules that need types included | 116 s, 5.6 GB | 10 s, 0.9 GB |
| the OpenFrame app | 57 s, 2.1 GB | 9 s, 0.9 GB |
| the OpenFrame app, rules that need types | 87 s, 6.5 GB | 9 s, 2.0 GB |
| the hub | 63 s, 1.3 GB | 3 s, 1.4 GB |

## Use

```bash
npm i -D --save-exact oxlint@1.100.0 oxlint-tsgolint@7.1.2000   # the second only for the rules that need types
```

```ts
// oxlint.config.mts
import { defineLint } from '@flamingo-stack/openframe-frontend-core/oxlint-config';
import next from '@flamingo-stack/openframe-frontend-core/oxlint-config/next';
import tests, { testSettings } from '@flamingo-stack/openframe-frontend-core/oxlint-config/tests';
import { defineConfig } from 'oxlint';

export default defineConfig(
  defineLint({
    blocks: [
      ...next,
      ...tests,
      { name: 'my-app/local', files: ['**/*.{ts,tsx}'], rules: { /* only what is this repo's */ } },
    ],
    settings: testSettings,
    maxWarnings: 0,
  }),
);
```

`defineLint` (`./define.js`) documents its options. A later block wins over an earlier one.

## Layers

| Import `.../oxlint-config/…` | Contents | Use in |
|---|---|---|
| `base` | JavaScript and TypeScript recommended, import order, unused imports, this package's own rules | any JS/TS package |
| `next` | `base` + Next, React, hooks, accessibility and import rules | Next apps, and this library |
| `react` | `base` + the hooks rules | React without Next (Vite, Tauri) |
| `relay`, `storybook`, `tests` | additive | repos with those |
| `type-checked` | floating promises, the unsafe-`any` family, misused await | with `typeAware: true`, as `...typeCheckedIn(new URL('./tsconfig.json', import.meta.url))` |
| `presets` | the recommended sets as plain rule lists | a repo that holds fewer rules (the hub) |

The Prettier preset is `@flamingo-stack/openframe-frontend-core/prettier-config`.

Oxlint has no presets, so `./presets.js` writes them out, every rule an `error`.

## What to know before changing it

- **Versions are exact, and the same in every repo.** Oxlint calls its support for JavaScript plugins alpha and keeps it
  out of its version promises. `./plugin.js` (our rules), Relay, Storybook, Testing Library and import order are such
  plugins. Move a version with `npm run lint:config-smoke`, which plants a mistake per plugin.
- **A rule that does not run is silent.** Oxlint matches nothing for a file pattern it does not know (`@(a|b)`) and skips
  what git ignores. `defineLint` translates or refuses such a pattern, and refuses a rule whose plugin it does not know.
- **A file named `…-min`, `…_min` or `….min` is never read**: Oxlint takes it for minified code, and no setting changes that.
  `flamingo/no-unread-file` reports an import of one.
- **No list of paths to keep up.** Lint reads what git does not ignore, and the typed rules what `tsconfig.json` includes:
  a new build folder goes into `.gitignore` and nowhere else. A block names kinds of files: a path to one file is refused.
- **An exception stands in the file it is about**: `oxlint-disable <rule> -- <why>` (`flamingo/disable-says-why`). Lint
  refuses one without a reason and one nothing needs, and the review shows a person every new one.
- **A page has breadcrumbs, never a back button** (`flamingo/no-page-back`, in `base`). A step inside a window (a booking's form
  to its calendar) has no address: it keeps `StepBackButton`, and its file says so in such a comment.
- **ESLint is still installed, and never run**: Testing Library's and the import plugin load it as a library.
- Known difference: `typescript/no-unnecessary-type-assertion` finds about half of what ESLint's did.
