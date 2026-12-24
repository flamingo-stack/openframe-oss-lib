#!/usr/bin/env node
/**
 * Fails on a circular import between modules in `src/`: a cycle makes a module read an export before it is set, an
 * `undefined` that depends on which file loaded first.
 *
 * It parses every file once and looks for loops in the import graph, so it takes seconds. `import/no-cycle` answered
 * the same question in 23 minutes (2026-12-24) and held up every review of this package. The app has the same check
 * (openframe-oss-frontend, apps/web/scripts/check-import-cycles.mjs).
 *
 * The bar is the one that rule held: a loop of up to MAX_CYCLE_FILES files. Longer ones exist through the barrels;
 * `--all` lists every file's shortest loop, whatever its length.
 *
 * Usage: node scripts/check-import-cycles.mjs [--all]
 */
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import ts from 'typescript';

/** `import/no-cycle` with `maxDepth: 3`: the importing file and up to three more. */
const MAX_CYCLE_FILES = process.argv.includes('--all') ? Infinity : 4;

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const src = path.join(root, 'src');
const { config } = ts.readConfigFile(path.join(root, 'tsconfig.json'), ts.sys.readFile);
const { options } = ts.parseJsonConfigFileContent(config, ts.sys, root);
// Read from disk, not from tsconfig: it leaves the stories out, and a story can be half of a cycle.
const files = ts.sys
  .readDirectory(src, ['.ts', '.tsx', '.js', '.jsx', '.mjs', '.cjs'], ['**/icons-v2-generated/**'])
  .map(file => path.normalize(file))
  .filter(file => !file.endsWith('.d.ts'));
const known = new Set(files);
const cache = ts.createModuleResolutionCache(root, name => name, options);

const allTypes = named => named.elements.length > 0 && named.elements.every(element => element.isTypeOnly);

/** Whether a statement is erased at build time: it imports or re-exports types alone. */
function isErased(statement) {
  if (ts.isExportDeclaration(statement)) {
    const names = statement.exportClause;
    return statement.isTypeOnly || Boolean(names && ts.isNamedExports(names) && allTypes(names));
  }
  const clause = statement.importClause;
  if (!clause) return false;
  const names = clause.namedBindings;
  return clause.isTypeOnly || Boolean(!clause.name && names && ts.isNamedImports(names) && allTypes(names));
}

/** The files of `src/` that `file` loads: its imports, its re-exports and its `import()` calls. */
function importsOf(file) {
  const source = ts.createSourceFile(file, fs.readFileSync(file, 'utf8'), ts.ScriptTarget.Latest);
  const found = new Set();
  const add = specifier => {
    const { resolvedModule } = ts.resolveModuleName(specifier, file, options, ts.sys, cache);
    const target = resolvedModule && path.normalize(resolvedModule.resolvedFileName);
    if (target && target !== file && known.has(target)) found.add(target);
  };
  const visit = node => {
    if (ts.isImportDeclaration(node) || ts.isExportDeclaration(node)) {
      if (node.moduleSpecifier && !isErased(node)) add(node.moduleSpecifier.text);
      return;
    }
    if (ts.isCallExpression(node) && node.expression.kind === ts.SyntaxKind.ImportKeyword) {
      const [specifier] = node.arguments;
      if (specifier && ts.isStringLiteralLike(specifier)) add(specifier.text);
    }
    ts.forEachChild(node, visit);
  };
  visit(source);
  return [...found];
}

const graph = new Map(files.map(file => [file, importsOf(file)]));
const edges = [...graph.values()].reduce((sum, targets) => sum + targets.length, 0);
// Every import failing to resolve would look exactly like a clean graph.
if (edges === 0) throw new Error('check-import-cycles resolved no imports: is tsconfig.json readable?');

/** The shortest way from `start` back to itself within `MAX_CYCLE_FILES` files, or null. */
function shortestCycle(start) {
  const cameFrom = new Map();
  let level = [start];
  for (let length = 1; level.length > 0 && length <= MAX_CYCLE_FILES; length++) {
    const next = [];
    for (const file of level) {
      for (const target of graph.get(file)) {
        if (target === start) {
          const trail = [start];
          for (let at = file; at !== start; at = cameFrom.get(at)) trail.unshift(at);
          return [start, ...trail];
        }
        if (cameFrom.has(target)) continue;
        cameFrom.set(target, file);
        next.push(target);
      }
    }
    level = next;
  }
  return null;
}

// One loop is found from each of its files: report it once.
const cycles = new Map();
for (const file of files) {
  const cycle = shortestCycle(file);
  if (cycle) cycles.set([...new Set(cycle)].sort().join('\n'), cycle);
}

if (cycles.size > 0) {
  console.error(`${cycles.size} circular import(s):`);
  for (const cycle of cycles.values())
    console.error(`  ${cycle.map(file => path.relative(root, file)).join('\n    → ')}`);
  console.error('Move what both sides need into a file that imports neither of them.');
  process.exit(1);
}
console.log(`No circular imports: ${files.length} files, ${edges} imports.`);
