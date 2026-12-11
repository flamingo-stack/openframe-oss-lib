import Link from '../../../embed-shims/next-link';
import type { SecurityStoryFigure } from '../../../types/security-story';
import { QUIET_LINK_CLASS } from '../../../utils/security-story-copy';
import { safeHref } from '../../chat/utils/compact-card-classes';
import { SECURITY_STORY_SECONDARY_CLASS } from './security-story-figures';

/** Where a figure is from: its study as a link (a web address only: the API's text is not trusted as a link), its name
 *  alone when the address is not one, else the story itself. */
export function SecurityStoryStudyLink({ figure }: { figure: SecurityStoryFigure }) {
  if (!figure.study) return <span className={SECURITY_STORY_SECONDARY_CLASS}>From the story</span>;
  const href = safeHref(figure.study.url);
  if (!href) return <span className={SECURITY_STORY_SECONDARY_CLASS}>{figure.study.name}</span>;
  return (
    <Link className={QUIET_LINK_CLASS} href={href} target="_blank" rel="noopener noreferrer">
      {figure.study.name}
    </Link>
  );
}
