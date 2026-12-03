import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join, relative } from 'node:path';
import { describe, expect, it } from 'vitest';
import { BRAND_LEGAL_NAME, BRAND_NAME, BRAND_PRODUCT_NAMES } from '../utils/platform-identity';

// The company name and the legal name are written ONCE, in utils/platform-identity.ts. Everything else reads
// BRAND_NAME / BRAND_LEGAL_NAME; a string that types either one fails here. Platform ids ('flamingo' as a key,
// a data-app-type, a host) are identifiers, not the name, and are not matched.
const SRC = join(__dirname, '..');
const OWNER = join(SRC, 'utils', 'platform-identity.ts');

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap(name => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return name === '__tests__' || name === 'icons-v2-generated' ? [] : sources(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) ? [path] : [];
  });
}

// A quoted or JSX string that names the company: the legal name, or the name followed by a word ("Flamingo team").
const TYPED = [
  new RegExp(BRAND_LEGAL_NAME.replace(/[.,]/g, '\\$&')),
  new RegExp(`['"\`>][^'"\`<\\n]*(?<![-_./=@\\w])${BRAND_NAME}(?![-_./:\\w])[^'"\`<\\n]*['"\`<]`, 'i'),
];
const COMMENT = /^\s*(\/\/|\*|\/\*|\{\/\*)/;
// Strings whose only match is an identifier spelled like the name ('flamingo' alone, as a platform id or key).
const IDENTIFIER = new RegExp(`['"\`]${BRAND_NAME}['"\`]`);

describe('the company name has one source', () => {
  it('derives the product names from BRAND_NAME', () => {
    for (const name of Object.values(BRAND_PRODUCT_NAMES)) expect(name.startsWith(`${BRAND_NAME} `)).toBe(true);
  });

  it('is never typed outside utils/platform-identity.ts', () => {
    const typed: string[] = [];
    for (const file of sources(SRC)) {
      if (file === OWNER) continue;
      readFileSync(file, 'utf8')
        .split('\n')
        .forEach((line, i) => {
          if (COMMENT.test(line)) return;
          const stripped = line.replace(new RegExp(IDENTIFIER, 'g'), '');
          if (TYPED.some(re => re.test(stripped))) typed.push(`${relative(SRC, file)}:${i + 1}: ${line.trim()}`);
        });
    }
    expect(typed).toEqual([]);
  });
});
