import Link from '../../../embed-shims/next-link';
import { QUIET_LINK_CLASS, type SecurityStoryFigure } from '../../../types/security-story';
import { SECURITY_STORY_SECONDARY_CLASS } from './security-story-figures';

/** Where a figure is from: its study as a link, else the story itself. */
export function SecurityStoryStudyLink({ figure }: { figure: SecurityStoryFigure }) {
  if (!figure.study) return <span className={SECURITY_STORY_SECONDARY_CLASS}>From the story</span>;
  return (
    <Link className={QUIET_LINK_CLASS} href={figure.study.url} target="_blank" rel="noopener noreferrer">
      {figure.study.name}
    </Link>
  );
}
