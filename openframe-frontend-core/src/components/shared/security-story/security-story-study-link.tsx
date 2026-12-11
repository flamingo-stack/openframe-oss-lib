import Link from '../../../embed-shims/next-link';
import type { SecurityStoryFigure } from '../../../types/security-story';
import { QUIET_LINK_CLASS } from '../../../utils/security-story-copy';
import { safeHref } from '../../chat/utils/compact-card-classes';
import { Span } from '../../ui/typography';

/** Where a figure is from: its study as a link (a web address only: the API's text is not trusted as a link), its name
 *  alone when the address is not one, else the story itself. */
export function SecurityStoryStudyLink({ figure }: { figure: SecurityStoryFigure }) {
  if (!figure.study) return <Span tone="secondary">From the story</Span>;
  const href = safeHref(figure.study.url);
  if (!href) return <Span tone="secondary">{figure.study.name}</Span>;
  return (
    <Link className={QUIET_LINK_CLASS} href={href} target="_blank" rel="noopener noreferrer">
      {figure.study.name}
    </Link>
  );
}
