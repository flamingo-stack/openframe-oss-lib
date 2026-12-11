import type { SecurityStory } from '../../../types/security-story';
import { cn } from '../../../utils/cn';

/** "Details for your IT person": the technical facts and the CVE ids. */
export function StoryItDetails({ story }: { story: Pick<SecurityStory, 'itDetails' | 'cveIds'> }) {
  const rows = [
    ...(story.cveIds.length > 0 ? [{ label: 'Official names', value: story.cveIds.join(', '), code: true }] : []),
    ...story.itDetails.map(d => ({ label: d.label, value: d.value, code: false })),
  ];
  return (
    <dl className="flex flex-col">
      {rows.map(r => (
        <div
          key={r.label}
          className="grid grid-cols-1 gap-[var(--spacing-system-xxs)] border-b border-ods-border py-[var(--spacing-system-sf)] last:border-b-0 content-md:grid-cols-[minmax(0,1fr)_minmax(0,2fr)] content-md:gap-[var(--spacing-system-sf)]"
        >
          <dt className="font-bold text-ods-text-primary text-h6">{r.label}</dt>
          <dd className={cn('text-ods-text-secondary', r.code ? 'text-code' : 'text-h6')}>{r.value}</dd>
        </div>
      ))}
    </dl>
  );
}
