import type { SecurityStoryFixExample } from '../../../types/security-story';
import { demoPersonInSentence } from '../../../utils/demo-person';
import { fixExampleCompanyLine } from '../../../utils/security-story-copy';
import { P } from '../../ui/typography';
import { SecurityStoryFixResult } from './security-story-fix-result';

/** "6 minutes. Asked by Nora Quill, office manager. Approved by Theo Marsh, IT lead." */
function headLine({ minutes, askedBy, approvedBy }: SecurityStoryFixExample): string {
  const people = `Asked by ${demoPersonInSentence(askedBy)}.${approvedBy ? ` Approved by ${demoPersonInSentence(approvedBy)}.` : ''}`;
  return minutes ? `${minutes} ${minutes === 1 ? 'minute' : 'minutes'}. ${people}` : people;
}

/** Who the open example is about, over its chat: the kind of company, how long it took, who asked, how it ended. */
export function SecurityStoryFixExampleHead({ example }: { example?: SecurityStoryFixExample }) {
  return (
    <div className="flex items-start justify-between gap-[var(--spacing-system-mf)]">
      <div className="flex min-w-0 flex-1 flex-col gap-[var(--spacing-system-xxs)]">
        <P size="h3" loading={!example}>
          {example && fixExampleCompanyLine(example)}
        </P>
        {/* On a phone the line takes two, or one when nobody was asked: always two, so another example moves nothing. */}
        <P tone="secondary" loading={!example} className="min-h-[2lh] content-md:min-h-0">
          {example && headLine(example)}
        </P>
      </div>
      {/* On a phone the list right above says it, and the kind of company needs the whole line. */}
      <span className="hidden shrink-0 content-md:block">
        <SecurityStoryFixResult example={example} />
      </span>
    </div>
  );
}
