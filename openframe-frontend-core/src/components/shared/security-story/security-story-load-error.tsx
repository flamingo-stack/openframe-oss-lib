import { PageTrail } from '../../layout/page-trail';
import type { PageBreadcrumbParent } from '../../navigation/page-breadcrumbs';
import { LoadError } from '../../ui/error-state';

/**
 * A story's or a CVE's page whose request failed: the levels above it and a retry. Not the "not found" state, which
 * tells the reader the page does not exist and is only for the server's own 404.
 */
export function SecurityStoryLoadError({
  message,
  onRetry,
  breadcrumbs,
}: {
  message: string;
  onRetry: () => void;
  breadcrumbs?: readonly PageBreadcrumbParent[];
}) {
  return (
    <div className="flex flex-col gap-[var(--spacing-system-l)]">
      {breadcrumbs && <PageTrail parents={breadcrumbs} />}
      <LoadError message={message} onRetry={onRetry} />
    </div>
  );
}
