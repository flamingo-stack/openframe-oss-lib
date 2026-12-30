/**
 * The new-tab rule of a link in a host's own page, in this order:
 *   1. the caller's explicit tab (`openIn`);
 *   2. a named platform (`targetPlatform`): another one opens a new tab, this one (`currentSource`) does not;
 *   3. the address's origin (`isCrossOriginUrl`): another origin opens a new tab.
 *
 * Embed mode and a page the host has itself are decided before it is asked (`navLinkTarget`). No call site implements
 * its own variant of the rule.
 */

import { isCrossOriginUrl } from './is-cross-origin-url';

export interface DecideNewTabInput {
  href: string | null | undefined;
  targetPlatform?: string | null;
  openIn?: 'new-tab' | 'same-tab';
  /** Current chat source / platform identifier — caller-threaded.
   *  Empty string disables the platform-comparison branch (falls
   *  through to the origin-compare fallback). */
  currentSource: string;
}

export function decideNewTab(input: DecideNewTabInput): boolean {
  const { href, targetPlatform, openIn, currentSource } = input;

  if (openIn === 'new-tab') return true;
  if (openIn === 'same-tab') return false;
  // `currentSource` falsy guard: if empty, fall through to origin check.
  if (targetPlatform !== undefined && targetPlatform !== null && currentSource) {
    return targetPlatform !== currentSource;
  }
  if (!href) return false;
  return isCrossOriginUrl(href);
}
