import type { SecurityStory, SecurityStorySoftware } from '../../../types/security-story';
import { detailSlugOf } from '../../../utils/content-href';
import { SECURITY_STORY_ROW_CLASS } from './security-story-figures';
import { StoryRecordLink } from './security-story-record-link';

/** Where a product's page lives on the site that has it: the address used when no host composes one. */
const PRODUCT_BASE_PATH = '/vendor';

/** A product by name: a link to its directory page, or plain text when the directory does not list it. */
function SoftwareName({ software: { name, url } }: { software: SecurityStorySoftware }) {
  const slug = url ? detailSlugOf(url) : null;
  return slug ? (
    <StoryRecordLink name={name} type="vendor" slug={slug} basePath={PRODUCT_BASE_PATH} url={url} />
  ) : (
    <>{name}</>
  );
}

/** "The software with the problem": each product the story is about, the one a reader checks they run. Nothing else. */
export function StorySoftware({ software }: { software: SecurityStory['software'] }) {
  return (
    <div className="flex flex-col">
      {software.map(s => (
        <div key={`${s.vendorId ?? s.name}`} className={SECURITY_STORY_ROW_CLASS}>
          <h3 className="text-ods-text-primary text-h3">
            <SoftwareName software={s} />
          </h3>
        </div>
      ))}
    </div>
  );
}
