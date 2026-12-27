import { cn } from '../../utils/cn';
import { TextLineSkeleton } from '../loading/unified-skeleton';
import { LoadingItems } from '../ui/loading-scope';
import { EntityListCover } from './entity-list-cover';
import { ENTITY_LIST_TITLE_CLASS } from './entity-list-layout';
import { EntityListRow } from './entity-list-row';

/** `count` rows while their records are read. */
export function EntityListRowSkeletons({ count }: { count: number }) {
  return (
    <LoadingItems count={count}>
      {() => (
        <EntityListRow
          data-loading-item
          cover={<EntityListCover loading />}
          title={
            <span className={cn(ENTITY_LIST_TITLE_CLASS, 'w-full content-md:w-1/2')}>
              <TextLineSkeleton type="inherit" as="span" className="w-full" />
            </span>
          }
          date={<TextLineSkeleton type="inherit" as="span" className="w-24" />}
        />
      )}
    </LoadingItems>
  );
}
