'use client';

/**
 * THE preview of a link when it is shared: the page's Open Graph title, description and picture, drawn the way each
 * network draws them. Every "how it looks when shared" surface draws this one (the SEO editor, a campaign's post, a
 * story under review); never a generic card of its own.
 *
 * Each network's form is copied from what that network rendered for a real link (December 2026):
 * - Slack (a message's unfurl): the bold title, the description, the site's icon and name, the picture cropped on the right.
 * - LinkedIn (its Post Inspector): the picture full width, the bold title, then the bare domain. No description.
 * - X (a `summary_large_image` card in the timeline): the rounded picture with the title over its bottom, then
 *   "From <domain>" under it. No description.
 */

import type { ReactNode } from 'react';
import Image from '../../embed-shims/next-image';
import { cn } from '../../utils';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { LoadingWhen, useLoadingScope } from '../ui/loading-scope';

export type LinkShareNetwork = 'slack' | 'linkedin' | 'x';

/** The networks a link is shown for, in the order they are drawn. */
export const LINK_SHARE_NETWORKS: ReadonlyArray<{ network: LinkShareNetwork; label: string }> = [
  { network: 'slack', label: 'Slack' },
  { network: 'linkedin', label: 'LinkedIn' },
  { network: 'x', label: 'X' },
];

export interface LinkShareCard {
  /** The page's `og:title`. */
  title: string;
  /** The page's `og:description`; Slack shows it, LinkedIn and X do not. */
  description?: string | null;
  /** The page's `og:image`: the picture exactly as crawlers fetch it. */
  imageUrl?: string | null;
  /** The page's `og:site_name`, which Slack draws beside the site's icon. */
  siteName: string;
  /** The site's icon (its favicon), which Slack draws beside its name. */
  siteIcon?: string | null;
  /** The page's address; LinkedIn and X print its domain. */
  url: string;
}

export interface LinkSharePreviewProps extends LinkShareCard {
  network: LinkShareNetwork;
  /** Still read: the card draws its own loading form, the same size. */
  loading?: boolean;
  className?: string;
}

/** The address's host without `www.`, as LinkedIn and X print it. */
export function linkShareDomain(url: string): string {
  try {
    return new URL(url).hostname.replace(/^www\./, '');
  } catch {
    return url;
  }
}

/**
 * The picture, filling its box (the shim draws its own skeleton while loading). Unoptimized: it is the page's own
 * address on any host, shown exactly as a crawler fetches it.
 */
function Picture({ src, alt, loading }: { src?: string | null; alt: string; loading: boolean }) {
  if (!loading && !src) return null;
  return (
    <LoadingWhen loading={loading}>
      <Image src={src ?? ''} alt={alt} fill unoptimized className="object-cover" />
    </LoadingWhen>
  );
}

interface FormProps extends LinkShareCard {
  domain: string;
  className?: string;
}

function SlackForm({ title, description, imageUrl, siteName, siteIcon, className }: FormProps) {
  const loading = useLoadingScope();
  return (
    <div
      className={cn('flex max-w-[640px] overflow-hidden rounded-lg border border-ods-border bg-ods-card', className)}
    >
      <div className="flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-xxs)] p-[var(--spacing-system-sf)]">
        {loading ? (
          <>
            <TextLineSkeleton type="h3" />
            <TextLineSkeleton type="h6" lines={2} />
            <TextLineSkeleton as="span" type="h6" className="w-24" />
          </>
        ) : (
          <>
            <p className="text-ods-text-primary text-h3">{title}</p>
            {description && <p className="text-ods-text-secondary text-h6">{description}</p>}
            <span className="flex items-center gap-[var(--spacing-system-xsf)] text-ods-text-secondary text-h6">
              {siteIcon && (
                <Image src={siteIcon} alt="" width={16} height={16} unoptimized className="h-4 w-4 rounded-sm" />
              )}
              {siteName}
            </span>
          </>
        )}
      </div>
      {(loading || imageUrl) && (
        <div className="relative w-24 flex-shrink-0">
          <Picture src={imageUrl} alt={title} loading={loading} />
        </div>
      )}
    </div>
  );
}

function LinkedInForm({ title, imageUrl, domain, className }: FormProps) {
  const loading = useLoadingScope();
  return (
    <div className={cn('max-w-[552px] overflow-hidden rounded-lg border border-ods-border bg-ods-card', className)}>
      {(loading || imageUrl) && (
        <div className="relative aspect-[1.91/1] w-full">
          <Picture src={imageUrl} alt={title} loading={loading} />
        </div>
      )}
      <div className="flex flex-col gap-[var(--spacing-system-xxs)] p-[var(--spacing-system-sf)]">
        {loading ? (
          <>
            <TextLineSkeleton type="h3" />
            <TextLineSkeleton as="span" type="h6" className="w-24" />
          </>
        ) : (
          <>
            <p className="line-clamp-2 text-ods-text-primary text-h3">{title}</p>
            <span className="text-ods-text-secondary text-h6">{domain}</span>
          </>
        )}
      </div>
    </div>
  );
}

function XForm({ title, imageUrl, domain, className }: FormProps) {
  const loading = useLoadingScope();
  return (
    <div className={cn('flex max-w-[516px] flex-col gap-[var(--spacing-system-xxs)]', className)}>
      <div className="relative aspect-[1.91/1] w-full overflow-hidden rounded-2xl border border-ods-border bg-ods-card">
        <Picture src={imageUrl} alt={title} loading={loading} />
        {/* X writes the title over the picture, on a scrim that is dark in both themes. */}
        <span className="absolute inset-x-0 bottom-0 line-clamp-1 bg-gradient-to-t from-black/60 to-transparent px-[var(--spacing-system-sf)] pb-[var(--spacing-system-xsf)] pt-[var(--spacing-system-lf)] text-ods-text-on-dark text-h6">
          {loading ? <TextLineSkeleton as="span" type="h6" className="w-48" /> : title}
        </span>
      </div>
      {loading ? (
        <TextLineSkeleton as="span" type="h6" className="w-32" />
      ) : (
        <span className="text-ods-text-tertiary text-h6">From {domain}</span>
      )}
    </div>
  );
}

const NETWORK_FORMS: Record<LinkShareNetwork, (props: FormProps) => ReactNode> = {
  slack: SlackForm,
  linkedin: LinkedInForm,
  x: XForm,
};

/** One network's preview of the link. */
export function LinkSharePreview({ network, loading = false, ...card }: LinkSharePreviewProps) {
  const Form = NETWORK_FORMS[network];
  // Each form reads the scope itself, so it is its loading form inside any outer scope too.
  return (
    <LoadingWhen loading={loading}>
      <Form {...card} domain={linkShareDomain(card.url)} />
    </LoadingWhen>
  );
}

export interface LinkSharePreviewsProps extends LinkShareCard {
  /** Still read: every network's card draws its own loading form, the same size. */
  loading?: boolean;
  className?: string;
}

/** The link as every network draws it, each under its network's name. */
export function LinkSharePreviews({ loading = false, className, ...card }: LinkSharePreviewsProps) {
  return (
    <div className={cn('flex flex-col gap-[var(--spacing-system-mf)]', className)}>
      {LINK_SHARE_NETWORKS.map(({ network, label }) => (
        <div key={network} className="flex flex-col gap-[var(--spacing-system-xsf)]">
          <span className="text-ods-text-secondary text-h5">{label}</span>
          <LinkSharePreview network={network} loading={loading} {...card} />
        </div>
      ))}
    </div>
  );
}
