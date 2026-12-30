'use client';

import type React from 'react';
import { cn } from '../../utils/cn';
import { SITE_FRAME_WIDTH_CLASS } from '../../utils/site-frame';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import type { ActionsMenuGroup } from '../ui/actions-menu';
import { useLoadingScope } from '../ui/loading-scope';
import { PageActions, type PageActionButton } from '../ui/page-actions';
import { BackButton } from './back-button';
import { accentSentenceMarks } from './page-heading';
import { PageTitle } from './page-picture';

// Legacy interface for backward compatibility (layout version)
interface LegacyPageContainerProps {
  children: React.ReactNode;
  className?: string;
  /** Whether to apply full-width background to the entire section */
  fullWidthBackground?: boolean;
  /** Custom background style/className for the section wrapper */
  backgroundClassName?: string;
  /** Custom background style object */
  backgroundStyle?: React.CSSProperties;
  /** Custom padding for the content container (overrides default responsive padding) */
  contentPadding?: string;
  /** Custom max-width for the content container (default: the site's column, `SITE_FRAME_WIDTH_CLASS`) */
  maxWidth?: string;
  /** HTML element type for the container */
  as?: 'section' | 'div' | 'main' | 'article';
  /** HTML id for the container */
  id?: string;
}

// New advanced interface (UI version)
interface AdvancedPageContainerProps {
  /**
   * Page content
   */
  children: React.ReactNode;
  /**
   * Page variant determines layout structure
   */
  variant?: 'list' | 'detail' | 'form' | 'content';
  /**
   * Page title (displayed as h1)
   */
  title?: string;
  /**
   * Subtitle or description (supports both string and ReactNode)
   */
  subtitle?: string | React.ReactNode;
  /**
   * Back button configuration
   */
  backButton?: {
    label?: string;
    onClick: () => void;
  };
  /**
   * Header actions (buttons, controls, etc.)
   * Can be used together with or instead of `actions` prop
   */
  headerActions?: React.ReactNode;
  /**
   * Page action buttons configuration
   * Automatically renders PageActions component with appropriate variant:
   * - 'list' variant → 'icon-buttons' (collapses to menu on mobile)
   * - 'detail'/'form' variants → 'primary-buttons' (fixed bottom on mobile)
   */
  actions?: PageActionButton[];
  /**
   * Override the automatically determined PageActions variant
   */
  actionsVariant?: 'icon-buttons' | 'primary-buttons' | 'menu-primary';
  /**
   * Page action menu items configuration
   */
  menuActions?: ActionsMenuGroup[];
  /**
   * Custom header content (overrides title/subtitle)
   */
  headerContent?: React.ReactNode;
  /**
   * Container padding
   */
  padding?: 'none' | 'sm' | 'md' | 'lg';
  /**
   * Container background
   */
  background?: 'default' | 'card' | 'transparent';
  /**
   * Additional CSS classes for container
   */
  className?: string;
  /**
   * Additional CSS classes for content area
   */
  contentClassName?: string;
  /**
   * Whether to show the standard header section
   */
  showHeader?: boolean;
}

// Union type that supports both interfaces
export type PageContainerProps = LegacyPageContainerProps | AdvancedPageContainerProps;

// Type guard to determine which interface is being used
function isAdvancedProps(props: PageContainerProps): props is AdvancedPageContainerProps {
  return (
    'variant' in props ||
    'title' in props ||
    'subtitle' in props ||
    'backButton' in props ||
    'headerActions' in props ||
    'headerContent' in props ||
    'showHeader' in props ||
    'contentClassName' in props ||
    'actions' in props ||
    'actionsVariant' in props
  );
}

/**
 * @deprecated Use `PageLayout` from `'../layout/page-layout'` instead.
 *
 * Unified Page Container Component
 *
 * Supports both legacy layout patterns and advanced UI patterns:
 *
 * LEGACY USAGE (backward compatible):
 * <PageContainer backgroundClassName="bg-gray-100">
 *   <h1>Your Content</h1>
 * </PageContainer>
 *
 * ADVANCED USAGE (new features):
 * <PageContainer variant="detail" title="Page Title" backButton={{onClick: () => {}}}>
 *   <div>Your Content</div>
 * </PageContainer>
 */
export function PageContainer(props: PageContainerProps) {
  const inScope = useLoadingScope();
  if (isAdvancedProps(props)) {
    return renderAdvancedPageContainer(props, inScope);
  } else {
    return renderLegacyPageContainer(props);
  }
}

// Legacy implementation (preserves original behavior exactly)
function renderLegacyPageContainer({
  children,
  className = '',
  fullWidthBackground = true,
  backgroundClassName = 'bg-ods-bg',
  backgroundStyle,
  contentPadding,
  maxWidth = SITE_FRAME_WIDTH_CLASS,
  as: Component = 'section',
  id,
}: LegacyPageContainerProps) {
  const content = <div className={cn(maxWidth, contentPadding, 'mx-auto', className)}>{children}</div>;

  if (fullWidthBackground) {
    return (
      <Component className={cn('w-full', backgroundClassName)} style={backgroundStyle} id={id}>
        {content}
      </Component>
    );
  }

  // If fullWidthBackground is false, apply background to content container only
  return (
    <Component className="w-full" id={id}>
      <div className={cn(maxWidth, contentPadding, 'mx-auto', backgroundClassName, className)} style={backgroundStyle}>
        {children}
      </div>
    </Component>
  );
}

/** The header's title and subtitle lines, read by the header and by their skeletons. */
const PAGE_CONTAINER_TITLE_CLASS = 'text-ods-text-primary text-h2';
const PAGE_CONTAINER_SUBTITLE_CLASS = 'text-ods-text-secondary text-h6';

/** A page title that is read, while it is: one bar of the title's line, at its type step. */
function PageContainerTitleSkeleton({ className }: { className?: string }) {
  return <TextLineSkeleton type="h2" className={cn('w-64 max-w-full', className)} />;
}

/** A page subtitle that is read, while it is: one bar of the subtitle's line. */
function PageContainerSubtitleSkeleton({ className }: { className?: string }) {
  return <TextLineSkeleton type="h6" className={cn('w-80 max-w-full', className)} />;
}

// Advanced implementation (from UI component)
function renderAdvancedPageContainer(
  {
    children,
    variant = 'content',
    title,
    subtitle,
    backButton,
    headerActions,
    headerContent,
    actions,
    actionsVariant,
    menuActions,
    padding = 'none',
    background = 'transparent',
    className,
    contentClassName,
    showHeader = true,
  }: AdvancedPageContainerProps,
  inScope = false,
) {
  // A title or subtitle that is READ arrives as '' in a page's loading state (an absent one is undefined): it is
  // drawn as a bar of its line, so the header keeps its rows. A given one is the page's own words, drawn as is.
  const titleNode = title ? (
    <PageTitle className={PAGE_CONTAINER_TITLE_CLASS}>{accentSentenceMarks(title)}</PageTitle>
  ) : inScope && title === '' ? (
    <PageContainerTitleSkeleton />
  ) : null;
  const subtitleNode = subtitle ? (
    <div className={PAGE_CONTAINER_SUBTITLE_CLASS}>{subtitle}</div>
  ) : inScope && subtitle === '' ? (
    <PageContainerSubtitleSkeleton />
  ) : null;

  // Determine PageActions variant based on page variant
  const getActionsVariant = () => {
    if (actionsVariant) return actionsVariant;
    // List pages use icon-buttons (collapses to menu on mobile)
    if (variant === 'list') return 'icon-buttons';
    // Detail/form pages use primary-buttons (fixed bottom on mobile)
    return 'primary-buttons';
  };

  // Render actions component
  const renderActions = () => {
    if (!actions || actions.length === 0) return null;
    return <PageActions variant={getActionsVariant()} actions={actions} menuActions={menuActions} />;
  };

  // Check if we need bottom padding for mobile fixed actions
  const needsBottomPadding = actions && actions.length > 0 && getActionsVariant() === 'primary-buttons';

  const paddingClasses = {
    none: '',
    sm: 'p-4',
    md: 'p-6',
    lg: 'p-8',
  };

  const backgroundClasses = {
    default: 'bg-ods-bg',
    card: 'bg-ods-card',
    transparent: '',
  };

  const renderHeader = () => {
    if (!showHeader) return null;

    if (headerContent) {
      return <div className={cn('flex items-end justify-between gap-4')}>{headerContent}</div>;
    }

    if (variant === 'detail') {
      return (
        <div className="flex items-end justify-between gap-4 content-md:flex-col content-md:items-start content-md:justify-start content-lg:flex-row content-lg:items-end content-lg:justify-between">
          <div className="flex min-w-0 flex-1 flex-col gap-2">
            {/* Back Button */}
            {backButton && (
              <BackButton
                onClick={backButton.onClick}
                label={backButton.label}
                className="hidden content-md:inline-flex"
              />
            )}

            {/* Title */}
            {titleNode}

            {/* Subtitle */}
            {subtitleNode}
          </div>

          {/* Header Actions */}
          {(headerActions || actions) && (
            <div className="flex shrink-0 items-center gap-2">
              {headerActions}
              {renderActions()}
            </div>
          )}
        </div>
      );
    }

    if (variant === 'list') {
      return (
        <div className="flex items-center justify-between gap-4 content-md:flex-col content-md:items-start content-md:justify-start content-lg:flex-row content-lg:items-center content-lg:justify-between">
          <div className="flex min-w-0 flex-1 flex-col gap-1">
            {/* Back Button */}
            {backButton && (
              <BackButton
                onClick={backButton.onClick}
                label={backButton.label}
                className="hidden content-md:inline-flex"
              />
            )}

            {titleNode}
            {subtitleNode}
          </div>

          {/* Header Actions */}
          {(headerActions || actions) && (
            <div className="flex shrink-0 items-center gap-3">
              {headerActions}
              {renderActions()}
            </div>
          )}
        </div>
      );
    }

    if (variant === 'form') {
      return (
        <div className="flex items-end justify-between gap-4 content-md:flex-col content-md:items-start content-md:justify-start content-lg:flex-row content-lg:items-end content-lg:justify-between">
          <div className="flex min-w-0 flex-1 flex-col gap-2">
            {/* Back Button */}
            {backButton && (
              <BackButton
                onClick={backButton.onClick}
                label={backButton.label}
                className="hidden content-md:inline-flex"
              />
            )}

            {titleNode}
          </div>

          {/* Header Actions */}
          {(headerActions || actions) && (
            <div className="flex shrink-0 items-center gap-4">
              {headerActions}
              {renderActions()}
            </div>
          )}
        </div>
      );
    }

    // Default content header
    return (
      <div className="flex items-center justify-between gap-4 content-md:flex-col content-md:items-start content-md:justify-start content-lg:flex-row content-lg:items-center content-lg:justify-between">
        {(titleNode || subtitleNode) && (
          <div className="flex min-w-0 flex-1 flex-col gap-1">
            {titleNode}
            {subtitleNode}
          </div>
        )}

        {(headerActions || actions) && (
          <div className="flex shrink-0 items-center gap-3">
            {headerActions}
            {renderActions()}
          </div>
        )}
      </div>
    );
  };

  const getContainerClasses = () => {
    const baseClasses = ['flex flex-col w-full', backgroundClasses[background], paddingClasses[padding]];

    switch (variant) {
      case 'list':
        return cn(baseClasses, 'gap-4 content-md:gap-6', className);
      case 'detail':
        return cn(baseClasses, 'gap-4 content-md:gap-6', className);
      case 'form':
        return cn(baseClasses, 'gap-6 content-md:gap-10', className);
      case 'content':
      default:
        return cn(baseClasses, 'gap-4 content-md:gap-6', className);
    }
  };

  const getContentClasses = () => {
    // Add bottom padding on mobile when using primary-buttons variant (fixed bottom bar)
    const mobilePadding = needsBottomPadding ? 'pb-28 content-md:pb-0' : '';

    switch (variant) {
      case 'detail':
        return cn('flex-1 overflow-auto', mobilePadding, contentClassName);
      case 'list':
        return cn('flex flex-col gap-4 content-md:gap-6', mobilePadding, contentClassName);
      case 'form':
        return cn('flex flex-col gap-4 content-md:gap-10', mobilePadding, contentClassName);
      case 'content':
      default:
        return cn('flex-1', mobilePadding, contentClassName);
    }
  };

  return (
    <div className={getContainerClasses()}>
      {renderHeader()}

      <div className={getContentClasses()}>{children}</div>
    </div>
  );
}

/** @deprecated Use `PageLayout` from `'../layout/page-layout'` instead. */
export const ListPageContainer = (props: Omit<AdvancedPageContainerProps, 'variant'>) => (
  <PageContainer {...props} variant="list" />
);

/** @deprecated Use `PageLayout` from `'../layout/page-layout'` instead. */
export const DetailPageContainer = (props: Omit<AdvancedPageContainerProps, 'variant'>) => (
  <PageContainer {...props} variant="detail" />
);

/** @deprecated Use `PageLayout` from `'../layout/page-layout'` instead. */
export const FormPageContainer = (props: Omit<AdvancedPageContainerProps, 'variant'>) => (
  <PageContainer {...props} variant="form" />
);

/** @deprecated Use `PageLayout` from `'../layout/page-layout'` instead. */
export const ContentPageContainer = (props: Omit<AdvancedPageContainerProps, 'variant'>) => (
  <PageContainer {...props} variant="content" />
);

/** @deprecated Use `PageLayout` from `'../layout/page-layout'` instead. */
export default PageContainer;
