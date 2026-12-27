import { cn } from '../../utils/cn';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { LoadingItems } from '../ui/loading-scope';
import { AUTHORED_TITLE_CLASS } from './authored-content-layout';
import { AuthoredCover } from './authored-cover';
import { AuthoredRow } from './authored-row';

/** `count` rows while their records are read. */
export function AuthoredRowSkeletons({ count }: { count: number }) {
  return (
    <LoadingItems count={count}>
      {() => (
        <AuthoredRow
          data-loading-item
          cover={<AuthoredCover loading />}
          title={
            <span className={cn(AUTHORED_TITLE_CLASS, 'w-full content-md:w-1/2')}>
              <TextLineSkeleton type="inherit" as="span" className="w-full" />
            </span>
          }
          date={<TextLineSkeleton type="inherit" as="span" className="w-24" />}
        />
      )}
    </LoadingItems>
  );
}
