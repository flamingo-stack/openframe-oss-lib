#!/usr/bin/env node
/**
 * Puts this checkout's build into the apps developed against THIS checkout, one whole file at a time.
 *
 *   node scripts/push-snapshot.mjs                    publish into this checkout's yalc store, then update every app of it
 *   node scripts/push-snapshot.mjs --to <app folder>  update that one app from the store (exit 3: `yalc link` it first)
 *
 * It replaces `yalc push`, for three reasons:
 *
 * 1. `yalc push` writes a new signature into the package's `package.json` every time. Every import of the package is
 *    resolved through that file, so Turbopack (Next 16.5.3) compiled the hub again, 37 seconds, and started a new set
 *    of PostCSS workers, 14 on a laptop, without ending the old set: two dev servers held 200 of them, 10 GB. The
 *    snapshot here carries no signature (`withoutSignature`), so `package.json` changes only when it really does.
 * 2. `yalc push` DELETES each changed file and then copies it. A dev server that looks in between finds a broken
 *    package, with the same result. Here a file is written beside the package and renamed over the old one, so every
 *    path always holds a whole file, and a file the build no longer has is deleted last.
 * 3. `yalc push` writes to every app ever linked from the store. Several checkouts of this library are open at once,
 *    one per change set, and an app that got its own stayed registered in the shared store, so another checkout's build
 *    replaced its library. Here an app takes a build only from its own library checkout (`libraryOf`).
 */
import { execFileSync } from 'node:child_process';
import { createHash, randomUUID } from 'node:crypto';
import { existsSync, lstatSync, readFileSync, realpathSync } from 'node:fs';
import {
  chmod,
  copyFile,
  mkdir,
  readdir,
  readFile,
  rename,
  rm,
  rmdir,
  stat,
  symlink,
  writeFile,
} from 'node:fs/promises';
import { homedir } from 'node:os';
import { dirname, join, relative, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const PACKAGE_ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
/** Written by the coding plugin's change-set tool into the manifest of a set that holds its own library worktree. */
const LIBRARY_ENV = 'CHANGE_SET_WT_OPENFRAME_OSS_LIB';
const STORE_ENV = 'YALC_STORE_FOLDER';
/** Where a plain `yalc add` or `yalc link` registers an app, whatever change set the app is in. */
const GLOBAL_STORE = join(homedir(), '.yalc');
const FILES_AT_ONCE = 32;
/** `--to` an app that was never linked: only `yalc link` can add it. */
export const NOT_LINKED = 3;

const git = (cwd, ...args) => {
  try {
    return execFileSync('git', args, { cwd, encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] }).trim();
  } catch {
    return '';
  }
};
const real = path => (existsSync(path) ? realpathSync(path) : resolve(path));
const readJson = path => {
  try {
    return JSON.parse(readFileSync(path, 'utf8'));
  } catch {
    return null;
  }
};

/** The environment of the change set the checkout at `dir` is in; `{}` in none, or once it moved to another branch. */
function changeSetEnv(dir) {
  const pointer = git(dir, 'rev-parse', '--path-format=absolute', '--git-path', 'change-set');
  if (!pointer || !existsSync(pointer)) return {};
  const manifest = readJson(readFileSync(pointer, 'utf8').trim());
  const branch = git(dir, 'branch', '--show-current');
  if (!manifest || (branch && manifest.branch && branch !== manifest.branch)) return {};
  return manifest.env ?? {};
}

/** The library worktree the change set of the app at `dir` holds, or null: such an app uses the main clone. */
export function libraryOf(dir) {
  const library = changeSetEnv(dir)[LIBRARY_ENV];
  return library ? real(library) : null;
}

/**
 * This library checkout: its root, whether it is the main clone, and the one yalc store it may publish into. The store
 * comes from the checkout's own change set, never from an inherited variable: a shell of another change set carries
 * that set's store, and publishing there would hand its apps this checkout's build.
 */
export function thisLibrary(packageRoot = PACKAGE_ROOT, inheritedStore = process.env[STORE_ENV]) {
  const root = real(git(packageRoot, 'rev-parse', '--show-toplevel') || join(packageRoot, '..'));
  const isMain =
    git(root, 'rev-parse', '--path-format=absolute', '--git-dir') ===
    git(root, 'rev-parse', '--path-format=absolute', '--git-common-dir');
  const env = changeSetEnv(root);
  const inSet = Boolean(env[LIBRARY_ENV]) && real(env[LIBRARY_ENV]) === root;
  if (!inSet && !isMain) {
    throw new Error(
      `${root} is in no change set, so no app is developed against it. Open one with /coding:change-set.`,
    );
  }
  const store = inSet ? env[STORE_ENV] : GLOBAL_STORE;
  if (inheritedStore && real(inheritedStore) !== real(store)) {
    console.warn(`[push-snapshot] ${STORE_ENV} names another change set's store; using this checkout's: ${store}`);
  }
  return { root, isMain, store };
}

/** Whether the app at `dir` is developed against `library`. */
export function belongsTo(dir, library) {
  const own = libraryOf(dir);
  return own ? own === library.root : library.isMain;
}

/** Every file under `dir` as a relative path, `node_modules` left out. */
async function filesUnder(dir, base = dir) {
  if (!existsSync(dir)) return [];
  const entries = await readdir(dir, { withFileTypes: true });
  const nested = await Promise.all(
    entries.map(entry => {
      const path = join(dir, entry.name);
      if (entry.isDirectory()) return entry.name === 'node_modules' ? [] : filesUnder(path, base);
      return [relative(base, path)];
    }),
  );
  return nested.flat();
}

async function inPool(items, work) {
  const queue = items.values();
  await Promise.all(
    Array.from({ length: FILES_AT_ONCE }, async () => {
      for (const item of queue) await work(item);
    }),
  );
}

const digest = async path =>
  createHash('sha256')
    .update(await readFile(path))
    .digest('hex');

async function sameFile(a, b) {
  const [one, other] = await Promise.all([stat(a), stat(b)]);
  return one.size === other.size && (await digest(a)) === (await digest(b));
}

/**
 * Makes `to` hold exactly the files of `from`, never leaving a path of both missing or half written: new files first,
 * then the changed ones that import them, then `package.json`, and what is gone last.
 */
export async function syncInPlace(from, to) {
  const [wanted, held] = await Promise.all([filesUnder(from), filesUnder(to)]);
  const had = new Set(held);
  const added = wanted.filter(file => !had.has(file));
  const changed = [];
  await inPool(
    wanted.filter(file => had.has(file)),
    async file => {
      if (!(await sameFile(join(from, file), join(to, file)))) changed.push(file);
    },
  );
  const keep = new Set(wanted);
  const gone = held.filter(file => !keep.has(file));

  // Beside the package and on its disk, so a rename is atomic and nothing that watches the package sees it.
  const staging = join(dirname(to), `.push-${randomUUID()}`);
  await mkdir(staging, { recursive: true });
  let staged = 0;
  const put = async file => {
    const temporary = join(staging, String((staged += 1)));
    const target = join(to, file);
    await copyFile(join(from, file), temporary);
    await chmod(temporary, (await stat(join(from, file))).mode);
    await mkdir(dirname(target), { recursive: true });
    await rename(temporary, target);
  };
  try {
    await inPool(added, put);
    await inPool(
      changed.filter(file => file !== 'package.json'),
      put,
    );
    if (changed.includes('package.json')) await put('package.json');
    await inPool(gone, file => rm(join(to, file), { force: true }));
    const folders = [...new Set(gone.map(file => dirname(file)))].sort((a, b) => b.length - a.length);
    for (const folder of folders) {
      for (let dir = folder; dir !== '.'; dir = dirname(dir)) {
        try {
          await rmdir(join(to, dir));
        } catch {
          break; // not empty, or already removed with a folder below it
        }
      }
    }
  } finally {
    await rm(staging, { recursive: true, force: true });
  }
  return { added: added.length, changed: changed.length, gone: gone.length };
}

/** Takes yalc's per-publish signature out of a stored snapshot; yalc itself compares its own `yalc.sig` file. */
async function withoutSignature(snapshot) {
  const path = join(snapshot, 'package.json');
  const { yalcSig, ...manifest } = readJson(path) ?? {};
  if (!yalcSig) return;
  const temporary = join(dirname(snapshot), `.push-${randomUUID()}`);
  await writeFile(temporary, `${JSON.stringify(manifest, null, 2)}\n`);
  await rename(temporary, path);
}

/** Updates the app at `dir`: its `.yalc` copy, and what its `node_modules` holds when that is not already a link to it. */
async function updateApp(dir, name, snapshot) {
  const copy = join(dir, '.yalc', name);
  const result = await syncInPlace(snapshot, copy);
  const installed = join(dir, 'node_modules', name);
  const isLink = lstatSync(installed, { throwIfNoEntry: false })?.isSymbolicLink() ?? false;
  if (isLink && real(installed) === real(copy)) return result;
  // `yalc add` installs a real folder and says so in the lock file; `yalc link` a link, which `npm ci` replaces.
  if (readJson(join(dir, 'yalc.lock'))?.packages?.[name]?.file) {
    await syncInPlace(snapshot, installed);
    return result;
  }
  await mkdir(dirname(installed), { recursive: true });
  const link = `${installed}.${randomUUID()}`;
  await symlink(relative(dirname(installed), copy), link);
  if (!isLink) await rm(installed, { recursive: true, force: true });
  await rename(link, installed);
  return result;
}

/** Every app linked to the package from one of `stores`, each once. */
function appsLinkedFrom(stores, name) {
  const apps = stores.flatMap(store => readJson(join(store, 'installations.json'))?.[name] ?? []);
  return [...new Set(apps.filter(dir => existsSync(dir)).map(real))];
}

export async function pushSnapshot({
  packageRoot = PACKAGE_ROOT,
  only = null,
  publish = !only,
  inheritedStore,
  globalStore = GLOBAL_STORE,
} = {}) {
  const library = thisLibrary(packageRoot, inheritedStore);
  const { name, version } = readJson(join(packageRoot, 'package.json'));
  if (publish) {
    const args = ['publish', '--changed', '--no-scripts', '--store-folder', library.store];
    execFileSync('yalc', args, { cwd: packageRoot, stdio: 'inherit' });
  }
  const snapshot = join(library.store, 'packages', name, version);
  // An app of this change set that was linked in a plain terminal is registered in the global store only.
  const linked = appsLinkedFrom([library.store, globalStore], name);
  const apps = only ? linked.filter(dir => dir === real(only)) : linked;
  if (!existsSync(snapshot) || (only && apps.length === 0)) return { updated: [], skipped: [], linked: false };
  await withoutSignature(snapshot);

  const updated = [];
  const skipped = [];
  for (const dir of apps) {
    if (!belongsTo(dir, library)) {
      skipped.push(dir);
      console.log(`[push-snapshot] left alone, it uses another library checkout: ${dir}`);
      continue;
    }
    const { added, changed, gone } = await updateApp(dir, name, snapshot);
    updated.push(dir);
    console.log(`[push-snapshot] ${added} new, ${changed} changed, ${gone} removed: ${dir}`);
  }
  if (updated.length === 0) console.warn(`[push-snapshot] no app uses this library checkout: ${library.root}`);
  return { updated, skipped, linked: true };
}

if (process.argv[1] && import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href) {
  const at = process.argv.indexOf('--to');
  const only = at === -1 ? null : process.argv[at + 1];
  if (at !== -1 && !only) {
    console.error('usage: push-snapshot.mjs [--to <app folder>]');
    process.exit(2);
  }
  try {
    const { linked, skipped } = await pushSnapshot({ only, inheritedStore: process.env[STORE_ENV] });
    if (only && !linked) process.exit(NOT_LINKED);
    if (only && skipped.length) process.exit(1);
  } catch (error) {
    console.error(`[push-snapshot] ${error.message}`);
    process.exit(1);
  }
}
