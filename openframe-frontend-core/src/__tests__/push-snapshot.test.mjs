import { execFileSync } from 'node:child_process';
import {
  existsSync,
  lstatSync,
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  realpathSync,
  rmSync,
  symlinkSync,
  writeFileSync,
} from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { belongsTo, pushSnapshot, syncInPlace, thisLibrary } from '../../scripts/push-snapshot.mjs';

const NAME = '@flamingo-stack/openframe-frontend-core';
let root;
const git = (cwd, ...args) => execFileSync('git', args, { cwd, stdio: 'pipe', encoding: 'utf8' }).trim();
const write = (path, text) => {
  mkdirSync(dirname(path), { recursive: true });
  writeFileSync(path, text);
};
const repository = dir => {
  mkdirSync(dir, { recursive: true });
  git(dir, 'init', '-q', '-b', 'main');
  git(dir, '-c', 'user.name=t', '-c', 'user.email=t@example.com', 'commit', '-q', '--allow-empty', '-m', 'x');
  return dir;
};
const worktree = (clone, dir, branch) => {
  git(clone, 'worktree', 'add', '-q', '-b', branch, dir);
  return dir;
};
/** A change set `slug` on branch `slug`: its manifest, and a pointer to it in every checkout of it. */
const changeSet = (slug, checkouts, library) => {
  const folder = join(root, '.pairs', slug);
  const env = { YALC_STORE_FOLDER: join(folder, '.yalc-store') };
  if (library) env.CHANGE_SET_WT_OPENFRAME_OSS_LIB = library;
  const manifest = join(folder, 'change-set.json');
  write(manifest, JSON.stringify({ slug, branch: slug, env }));
  for (const dir of checkouts) {
    write(git(dir, 'rev-parse', '--path-format=absolute', '--git-path', 'change-set'), manifest);
  }
  return env.YALC_STORE_FOLDER;
};
const library = dir => {
  write(join(dir, 'openframe-frontend-core/package.json'), JSON.stringify({ name: NAME, version: '1.0.0' }));
  return dir;
};
const packageOf = dir => join(dir, 'openframe-frontend-core');
/** What a publish leaves in a store, and the apps linked from it. */
const publish = (store, text, apps) => {
  const snapshot = join(store, 'packages', NAME, '1.0.0');
  write(join(snapshot, 'package.json'), JSON.stringify({ name: NAME, version: '1.0.0' }));
  write(join(snapshot, 'dist/index.js'), text);
  write(join(store, 'installations.json'), JSON.stringify({ [NAME]: apps }));
};
const built = app => readFileSync(join(app, 'node_modules', NAME, 'dist/index.js'), 'utf8');

beforeEach(() => {
  root = realpathSync(mkdtempSync(join(tmpdir(), 'push-snapshot-')));
});
afterEach(() => rmSync(root, { recursive: true, force: true }));

describe('syncInPlace', () => {
  it('makes the copy equal, and leaves no temporary file or empty folder', async () => {
    const [from, to] = [join(root, 'from'), join(root, 'apps/to')];
    write(join(from, 'package.json'), '{"sig":2}');
    write(join(from, 'dist/same.js'), 'same');
    write(join(from, 'dist/changed.js'), 'new');
    write(join(from, 'dist/chunks/added.js'), 'added');
    write(join(to, 'package.json'), '{"sig":1}');
    write(join(to, 'dist/same.js'), 'same');
    write(join(to, 'dist/changed.js'), 'old');
    write(join(to, 'dist/old/deep/gone.js'), 'gone');
    write(join(to, 'node_modules/kept/index.js'), 'kept');
    const untouched = lstatSync(join(to, 'dist/same.js')).ino;

    expect(await syncInPlace(from, to)).toEqual({ added: 1, changed: 2, gone: 1 });
    expect(readFileSync(join(to, 'dist/changed.js'), 'utf8')).toBe('new');
    expect(readFileSync(join(to, 'dist/chunks/added.js'), 'utf8')).toBe('added');
    expect(readFileSync(join(to, 'package.json'), 'utf8')).toBe('{"sig":2}');
    expect(lstatSync(join(to, 'dist/same.js')).ino).toBe(untouched);
    expect(existsSync(join(to, 'dist/old'))).toBe(false);
    expect(existsSync(join(to, 'node_modules/kept/index.js'))).toBe(true);
    expect(readdirSync(join(root, 'apps'))).toEqual(['to']);
    expect(await syncInPlace(from, to)).toEqual({ added: 0, changed: 0, gone: 0 });
  });

  it('never leaves a file of both missing or half written while it is replaced', async () => {
    const [from, to] = [join(root, 'from'), join(root, 'to')];
    const files = Array.from({ length: 40 }, (_, i) => `dist/${i}.js`);
    const [before, after] = ['a'.repeat(200_000), 'b'.repeat(200_000)];
    for (const file of files) {
      write(join(from, file), after);
      write(join(to, file), before);
    }
    let done = false;
    const sync = syncInPlace(from, to).finally(() => (done = true));
    let reads = 0;
    while (!done) {
      for (const file of files) {
        const text = readFileSync(join(to, file), 'utf8');
        expect(text === before || text === after).toBe(true);
        reads += 1;
      }
      await new Promise(resolve => setImmediate(resolve));
    }
    await sync;
    expect(reads).toBeGreaterThan(files.length);
  });
});

// Real git checkouts: seconds each on a busy machine.
describe('several library checkouts at once', { timeout: 60_000 }, () => {
  it('gives each app only the build of its own library, whatever store it is registered in', async () => {
    const main = library(repository(join(root, 'openframe-oss-lib')));
    const hub = repository(join(root, 'hub'));
    const [libA, libB] = ['set-a', 'set-b'].map(set => library(worktree(main, join(root, set, 'lib'), set)));
    const [hubA, hubB] = ['set-a', 'set-b'].map(set => worktree(hub, join(root, set, 'hub'), set));
    const hubNoLibrary = worktree(hub, join(root, 'set-c/hub'), 'set-c');
    const everyApp = [hub, hubA, hubB, hubNoLibrary, join(root, 'deleted')];
    const storeA = changeSet('set-a', [libA, hubA], libA);
    const storeB = changeSet('set-b', [libB, hubB], libB);
    changeSet('set-c', [hubNoLibrary], null);
    publish(storeA, 'A', everyApp);
    publish(storeB, 'B', everyApp);

    const pushA = await pushSnapshot({ packageRoot: packageOf(libA), publish: false, globalStore: storeB });
    const pushB = await pushSnapshot({ packageRoot: packageOf(libB), publish: false, globalStore: storeA });
    expect(pushA.updated).toEqual([hubA]);
    expect(pushA.skipped).toEqual([hub, hubB, hubNoLibrary]);
    expect(pushB.updated).toEqual([hubB]);
    expect([built(hubA), built(hubB)]).toEqual(['A', 'B']);

    const mainClone = thisLibrary(packageOf(main), undefined);
    expect(everyApp.slice(0, 4).filter(app => belongsTo(app, mainClone))).toEqual([hub, hubNoLibrary]);
  });

  it('reaches an app of its change set that a plain `yalc add` registered in the global store', async () => {
    const main = library(repository(join(root, 'openframe-oss-lib')));
    const lib = library(worktree(main, join(root, 'set-a/lib'), 'set-a'));
    const frontend = repository(join(root, 'frontend'));
    const app = worktree(frontend, join(root, 'set-a/frontend'), 'set-a');
    const globalStore = join(root, 'home/.yalc');
    publish(changeSet('set-a', [lib, app], lib), 'new', []);
    publish(globalStore, 'old', [frontend, app]);

    const push = await pushSnapshot({ packageRoot: packageOf(lib), publish: false, globalStore });
    expect(push).toEqual({ updated: [app], skipped: [frontend], linked: true });
    expect(built(app)).toBe('new');
  });

  it('publishes into its own store when the shell carries another change set', () => {
    const main = library(repository(join(root, 'openframe-oss-lib')));
    const lib = library(worktree(main, join(root, 'set-a/lib'), 'set-a'));
    const store = changeSet('set-a', [lib], lib);
    expect(thisLibrary(packageOf(lib), join(root, 'other/.yalc-store')).store).toBe(store);
  });

  it('refuses a library worktree that is in no change set', () => {
    const main = library(repository(join(root, 'openframe-oss-lib')));
    const stray = library(worktree(main, join(root, 'stray'), 'stray'));
    expect(() => thisLibrary(packageOf(stray), undefined)).toThrow(/in no change set/);
  });
});

describe('what the app has installed', { timeout: 60_000 }, () => {
  let app;
  let lib;
  let store;
  beforeEach(() => {
    const main = library(repository(join(root, 'openframe-oss-lib')));
    lib = library(worktree(main, join(root, 'set-a/lib'), 'set-a'));
    app = worktree(repository(join(root, 'hub')), join(root, 'set-a/hub'), 'set-a');
    store = changeSet('set-a', [lib, app], lib);
    publish(store, 'built', [app]);
  }, 60_000);
  const push = () => pushSnapshot({ packageRoot: packageOf(lib), only: app, globalStore: join(root, 'home/.yalc') });
  const installed = () => join(app, 'node_modules', NAME);

  it('leaves a link that is already right untouched', async () => {
    mkdirSync(join(app, '.yalc', NAME), { recursive: true });
    mkdirSync(dirname(installed()), { recursive: true });
    symlinkSync(join(app, '.yalc', NAME), installed());
    const { ino } = lstatSync(installed());
    await push();
    expect(lstatSync(installed()).ino).toBe(ino);
    expect(built(app)).toBe('built');
  });

  it('puts the link back over the folder an npm install left', async () => {
    write(join(installed(), 'dist/index.js'), 'from npm');
    await push();
    expect(lstatSync(installed()).isSymbolicLink()).toBe(true);
    expect(built(app)).toBe('built');
  });

  it('updates the folder of an app that installed the copy with `yalc add`', async () => {
    write(join(app, 'yalc.lock'), JSON.stringify({ packages: { [NAME]: { file: true } } }));
    write(join(installed(), 'dist/index.js'), 'older');
    await push();
    expect(lstatSync(installed()).isSymbolicLink()).toBe(false);
    expect(built(app)).toBe('built');
  });

  it('leaves package.json untouched when a publish only gave it a new yalc signature', async () => {
    const sign = yalcSig =>
      write(
        join(store, 'packages', NAME, '1.0.0/package.json'),
        JSON.stringify({ name: NAME, version: '1.0.0', yalcSig }),
      );
    const manifest = join(app, '.yalc', NAME, 'package.json');
    sign('first');
    await push();
    const { ino } = lstatSync(manifest);
    sign('second');
    await push();
    expect(lstatSync(manifest).ino).toBe(ino);
    expect(JSON.parse(readFileSync(manifest, 'utf8'))).toEqual({ name: NAME, version: '1.0.0' });
  });

  it('says so when the app was never linked from this store', async () => {
    publish(store, 'built', []);
    expect(await push()).toEqual({ updated: [], skipped: [], linked: false });
  });
});
