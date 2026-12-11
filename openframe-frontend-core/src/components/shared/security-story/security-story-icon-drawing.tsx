import { SECURITY_STORY_ICON } from '../../../utils/security-story-copy';

/** THE drawing of a story's icon paths: line art on the icon grid, in the text colour around it, sized by the caller. */
export function SecurityStoryIconDrawing({ paths, className }: { paths: readonly string[]; className: string }) {
  const box = SECURITY_STORY_ICON.viewBox;
  return (
    <svg
      viewBox={`0 0 ${box} ${box}`}
      className={className}
      fill="none"
      stroke="currentColor"
      strokeWidth={2}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden
    >
      {paths.map((d, i) => (
        <path key={i} d={d} />
      ))}
    </svg>
  );
}
