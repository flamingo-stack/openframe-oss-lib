import type { ContentRef } from './content-ref';

/** One record in a list of records: the page it opens, its cover and its day. */
export type EntityListItem = Pick<
  ContentRef,
  'type' | 'id' | 'slug' | 'url' | 'title' | 'image_url' | 'targetPlatform' | 'publishedAt'
>;

/** The records of one kind: how many there are, and the first page of them. */
export interface EntityListGroupData {
  type: string;
  /** The heading over the group ("Blog Posts", "Stories checked"). */
  label: string;
  total: number;
  items: EntityListItem[];
}
