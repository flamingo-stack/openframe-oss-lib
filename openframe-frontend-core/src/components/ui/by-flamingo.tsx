import { cn } from '../../utils/cn';
import { BRAND_NAME } from '../../utils/platform-identity';
import { FlamingoMarkIcon } from '../icons-v2-generated/logos/flamingo-mark-icon';

/** The two places the byline sits: beside a product's name, or under an app's sign-in form. */
const BYLINE_SIZES = {
  /** Beside a product's name in its lockup (OpenSec, OpenFrame): a quiet caption, the mark in Flamingo's pink. */
  caption: {
    frame: 'gap-[var(--spacing-system-xxs)] text-ods-text-muted text-h6',
    mark: 'size-3',
    markColor: undefined,
    name: 'font-heading',
  },
  /** At the foot of an app's sign-in screens: the mark in the text's colour, the name in the wordmark face. */
  footer: {
    frame: 'gap-[var(--spacing-system-xs)] text-ods-text-secondary text-h6',
    mark: 'h-4 w-4',
    markColor: 'currentColor',
    name: 'text-wordmark',
  },
} as const;

export interface ByFlamingoProps {
  /** The words before the mark. Default "by"; the sign-in screens say "Powered by". */
  lead?: string;
  /** Default `caption` (a product's lockup); `footer` under a sign-in form. */
  size?: keyof typeof BYLINE_SIZES;
  /** A `footer` byline keeps its small mark at every width (by default the mark grows from tablet up). */
  compact?: boolean;
  className?: string;
}

/**
 * THE "by flamingo" byline: the lead words, Flamingo's mark and its name as TEXT (`BRAND_NAME`), never a picture of the
 * word, so a rename or a font change reaches every lockup with no new artwork. Every place a Flamingo product credits
 * Flamingo draws this one.
 */
export function ByFlamingo({ lead = 'by', size = 'caption', compact = false, className }: ByFlamingoProps) {
  const look = BYLINE_SIZES[size];
  return (
    <span className={cn('inline-flex items-center whitespace-nowrap', look.frame, className)}>
      {lead}
      <FlamingoMarkIcon
        aria-hidden="true"
        className={cn('shrink-0', look.mark, size === 'footer' && !compact && 'md:h-5 md:w-5')}
        color={look.markColor}
      />
      <span className={look.name}>{BRAND_NAME}</span>
    </span>
  );
}
