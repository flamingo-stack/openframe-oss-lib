'use client';

/**
 * An author's page, top to bottom: where it is, the name as the page's title, one line on who they are, their picture
 * and links, and a `children` slot for what they published. THE one implementation behind the hub's `/authors/[slug]`
 * and embedded author pages: a host fetches the `AuthorProfile` however it likes and hands it in.
 *
 * Embed-ready: the picture goes through the host's image proxy (`proxyImageUrl`, else the ambient `ChatRuntime`'s;
 * with neither, its own address).
 */
import type React from 'react';
import type { AuthorProfile } from '../../types/entity-author';
import { cn } from '../../utils/cn';
import { formatBioText } from '../../utils/format';
import { useProxiedImageUrl } from '../chat/hooks/use-proxied-image-url';
import { PageTitleHeader } from '../layout/page-title-header';
import { InteractiveSkeleton, type TextLinesByBreakpoint } from '../loading/unified-skeleton';
import type { PageBreadcrumbParent } from '../navigation/page-breadcrumbs';
import { SocialIconRow, socialIconButtonProps, socialIconRowClass } from '../social-icon-row';
import { LoadingItems, useLoadingScope } from '../ui/loading-scope';
import { SquareAvatar } from '../ui/square-avatar';

export interface AuthorDetailViewProps {
  author: AuthorProfile;
  /** The levels above the page in its breadcrumb, outermost first ("Home", "Authors"). Omitted: the name alone. */
  parents?: readonly PageBreadcrumbParent[];
  /** Host-injected avatar-URL mapper — wins over the ambient runtime. */
  proxyImageUrl?: (url: string) => string;
  /** What the author published (`AuthoredContentList`), or anything else, below the profile. */
  children?: React.ReactNode;
  className?: string;
}

const NO_PARENTS: readonly PageBreadcrumbParent[] = [];
/** The view's layout, read by the view and by its loading form. */
const VIEW_CLASS = 'flex flex-col gap-[var(--spacing-system-xl)]';
const IDENTITY_ROW_CLASS = 'flex items-center gap-[var(--spacing-system-m)]';
/** Links a loading profile draws: a profile's typical row. */
const AUTHOR_SKELETON_SOCIALS = 5;
/** The usual length of the line that says who the author is, for its loading form. */
const LINE_LINES: TextLinesByBreakpoint = { phone: 6, md: 3, lg: 2 };

/** "Founder and CEO @ Flamingo. Built Vicarius…": the role and company, then the bio, as one line. */
function authorLine({ jobTitle, company, about }: AuthorProfile): string {
  const role = [jobTitle, company].filter(Boolean).join(' @ ');
  const bio = formatBioText(about);
  return role && bio ? `${role}. ${bio}` : role || bio;
}

export function AuthorDetailView({
  author,
  parents = NO_PARENTS,
  proxyImageUrl,
  children,
  className,
}: AuthorDetailViewProps) {
  // In a loading scope the host passes an empty profile: each part draws its own loading form, `children` its own.
  const loading = useLoadingScope();
  const picture = useProxiedImageUrl(loading ? null : author.avatarUrl, { proxyImageUrl }) || undefined;
  return (
    <div className={cn(VIEW_CLASS, className)}>
      <PageTitleHeader
        parents={parents}
        current={author.fullName}
        title={author.fullName}
        line={authorLine(author) || undefined}
        lineLines={LINE_LINES}
      />
      <div className={IDENTITY_ROW_CLASS} aria-hidden={loading || undefined}>
        <SquareAvatar
          variant="round"
          src={picture}
          alt={author.fullName}
          fallback={author.fullName}
          size="portrait"
          initialsClassName="text-h2"
        />
        {loading ? (
          <div className={socialIconRowClass(false, true)}>
            <LoadingItems count={AUTHOR_SKELETON_SOCIALS}>
              {() => <InteractiveSkeleton.Button data-loading-item {...socialIconButtonProps(false, true)} />}
            </LoadingItems>
          </div>
        ) : (
          <SocialIconRow
            bordered
            listItems
            links={author.socialLinks.map(link => ({
              platform: link.platform,
              href: link.url,
              label: `${author.fullName}'s ${link.platform}`,
            }))}
          />
        )}
      </div>
      {children}
    </div>
  );
}
