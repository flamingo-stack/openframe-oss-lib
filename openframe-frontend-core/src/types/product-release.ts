import type { BlogTag, TagAssoc } from './blog';
// Product Release Types
// Following the blog.ts pattern for consistency
import type { DataSync } from './data-sync';
import type { EntityAuthor } from './entity-author';
import type { PlatformRecord } from './platform';
import type { VideoTeaser, TranscriptWord, SpeakerMapping } from './video-processing';

export interface ChangelogEntry {
  title: string;
  description?: string;
  /**
   * Per-entry visibility flag. Optional so product releases (which always render
   * publicly) remain backwards compatible. Investor updates require this field
   * because each entry can be marked internal — see investor-update-utils.ts.
   */
  visibility?: 'public' | 'internal';
  /**
   * Optional per-entry classification chosen from the manager's `tagOptions`
   * (e.g. an owner, a priority, a severity). Product releases never set it.
   */
  tag?: string;
}

export interface ReleaseMedia {
  id: number;
  release_id: number;
  media_type: 'image' | 'video' | 'screenshot' | 'demo';
  media_url: string;
  display_order: number | null;
  title: string | null;
  description: string | null;
  created_at: string;
  updated_at: string;
  created_by: string;
}

export interface ProductReleaseGitHubLink {
  id: number;
  release_id: number;
  github_release_url: string; // Full URL (e.g., https://github.com/org/repo/releases/tag/v2.0.0)
  display_order: number | null;
  created_at: string;
}

export interface KnowledgeBaseLink {
  id: number;
  release_id: number;
  kb_article_path: string; // Relative path (e.g., /api/authentication/api-keys.md)
  display_order: number | null;
  created_at: string;
}

export interface ClickUpRoadmapTask {
  id: number;
  release_id: number;
  clickup_task_id: string; // Just the task ID - details from roadmap folder
  display_order: number | null;
  created_at: string;
}

export interface ClickUpDeliveryTask {
  id: number;
  release_id: number;
  clickup_task_id: string; // Just the task ID - details from delivery list
  display_order: number | null;
  created_at: string;
}

export interface ProductRelease {
  id: number;
  title: string;
  slug: string;
  /** Where the release opens, as the server answers it (absolute). */
  url?: string | null;
  version: string;
  summary: string | null;
  content: string | null;

  // Release metadata
  release_type: 'major' | 'minor' | 'patch' | 'beta' | 'alpha';
  release_status: 'alpha' | 'beta' | 'stable' | 'deprecated';
  release_date: string;

  // Changelog (JSONB arrays)
  features_added: ChangelogEntry[];
  bugs_fixed: ChangelogEntry[];
  improvements: ChangelogEntry[];
  breaking_changes: ChangelogEntry[];

  // External relationships (one-to-many)
  github_releases?: ProductReleaseGitHubLink[];
  knowledge_base_links?: KnowledgeBaseLink[];
  clickup_roadmap_tasks?: ClickUpRoadmapTask[];
  clickup_delivery_tasks?: ClickUpDeliveryTask[];
  release_media?: ReleaseMedia[];

  // Media (keeping featured_image for hero)
  featured_image: string | null;

  // Documentation
  migration_guide_url: string | null;
  documentation_url: string | null;

  // Video (youtube_url for embeds, main_video_url for AI processing)
  youtube_url: string | null;
  main_video_url: string | null;
  transcript: string | null;
  transcript_words_data?: TranscriptWord[];
  srt_content?: string | null;
  highlight_srt_content?: string | null;
  video_summary: string | null; // AI-generated summary from video transcription
  video_bites: VideoTeaser[]; // JSONB array of extracted video clips
  highlight_video_url: string | null;
  highlight_video_thumbnail: string | null;
  highlight_video_duration_ms: number | null;
  highlight_video_source: 'manual' | 'ai_generated' | null;
  main_video_thumbnail: string | null;
  ai_transcript_formatted?: string;
  speaker_mapping?: SpeakerMapping;
  ai_confidence_transcript: number | null;
  ai_confidence_video_summary: number | null; // Confidence for video-generated summary
  ai_confidence_summary: number | null; // Confidence for entity summary (Release Content Generation)

  // SEO
  seo_title: string | null;
  seo_description: string | null;
  seo_keywords: string | null;
  og_image_url: string | null;

  // Publishing
  status: 'draft' | 'published' | 'archived';
  published_at: string | null;
  author_id: string | null;

  // HubSpot marketing email (mirrors InvestorUpdate). `hubspot_email_id` is the
  // stored HubSpot email id; `hubspot_email_url` is computed by the admin GET
  // route from the production portal id (never persisted).
  hubspot_email_id?: string | null;
  hubspot_email_url?: string | null;
  /**
   * Hydrated by `getRelease` (detail) and `getReleases` (list) via
   * `hydrateAuthor` in the hub DAL. Optional so admin form + every existing
   * consumer that doesn't read author stay backward-compatible.
   */
  author?: EntityAuthor;

  // Timestamps
  created_at: string;
  updated_at: string;

  // Editor-provided AI generation instructions (steers Generate Content prompt)
  custom_instructions: string | null;

  // Analytics
  view_count: number;
  download_count: number;

  // Relations (populated by joins)
  platforms?: PlatformRecord[];
  tags?: BlogTag[];
  product_release_platforms?: Array<{
    platform_id: string;
    is_featured: boolean;
    featured_order: number | null;
    // The release DAL flattens the joined `platforms` row onto each junction
    // entry (`...platform.platforms`), so `name`/`display_name` are present at
    // runtime — `composeContentUrlFromPlatforms` reads `name` to resolve the
    // target platform. Declared here so callers can pass this array to the
    // `composeContentUrl` seam without a cast.
    name?: string;
    display_name?: string;
  }>;
  // Flat unified tag-association shape (hydrated by entity-tag-utils).
  product_release_tags?: TagAssoc[];
}

export interface CreateProductReleaseData {
  title: string;
  slug: string;
  version: string;
  summary?: string;
  content?: string;
  release_type: 'major' | 'minor' | 'patch' | 'beta' | 'alpha';
  release_status: 'alpha' | 'beta' | 'stable' | 'deprecated';
  release_date: string;
  features_added?: ChangelogEntry[];
  bugs_fixed?: ChangelogEntry[];
  improvements?: ChangelogEntry[];
  breaking_changes?: ChangelogEntry[];
  github_releases?: Array<{ github_release_url: string; display_order?: number }>;
  knowledge_base_links?: Array<{ kb_article_path: string; display_order?: number }>;
  clickup_roadmap_tasks?: Array<{ clickup_task_id: string; display_order?: number }>;
  clickup_delivery_tasks?: Array<{ clickup_task_id: string; display_order?: number }>;
  release_media?: Array<{
    media_type: 'image' | 'video' | 'screenshot' | 'demo';
    media_url: string;
    title?: string;
    description?: string;
    display_order?: number;
  }>;
  featured_image?: string;
  migration_guide_url?: string;
  documentation_url?: string;
  youtube_url?: string;
  main_video_url?: string;
  transcript?: string;
  srt_content?: string | null;
  highlight_srt_content?: string | null;
  video_summary?: string; // AI-generated summary from video transcription
  video_bites?: VideoTeaser[];
  highlight_video_url?: string | null;
  highlight_video_thumbnail?: string | null;
  highlight_video_duration_ms?: number | null;
  highlight_video_source?: 'manual' | 'ai_generated' | null;
  main_video_thumbnail?: string | null;
  seo_title?: string;
  seo_description?: string;
  seo_keywords?: string;
  og_image_url?: string;
  status: 'draft' | 'published' | 'archived';
  published_at?: string | null;
  author_id: string;
  platforms: string[]; // Array of platform IDs (UUIDs)
  featured_platform?: string; // Platform ID for featured
  tags: number[]; // Array of tag IDs
  custom_instructions?: string | null;
}

export type UpdateProductReleaseData = Partial<CreateProductReleaseData>;

export interface ProductReleaseFilters {
  platform?: string | 'all';
  tags?: string[];
  version?: string;
  release_type?: ('major' | 'minor' | 'patch' | 'beta' | 'alpha')[];
  release_status?: ('alpha' | 'beta' | 'stable' | 'deprecated')[];
  has_breaking_changes?: boolean;
  search?: string;
  featured?: boolean;
  status?: string;
  limit?: number;
  offset?: number;
  ids?: (number | string)[];
}

/** Releases a list page shows when the host states no `itemsPerPage`: what a server that hydrates it reads too. */
export const PRODUCT_RELEASES_PAGE_SIZE = 5;

export interface ProductReleaseListResponse {
  data: ProductRelease[];
  count: number;
  /** Where the releases are mirrored from, when the host states it (the page's sync line). */
  sync?: DataSync | null;
}

// GitHub Release interface (for wizard)
export interface GitHubRelease {
  id: string;
  tag_name: string;
  name: string;
  body: string;
  published_at: string;
  html_url: string;
  prerelease: boolean;
  draft: boolean;
}

// Release type options for dropdowns
export const releaseTypeOptions = [
  { value: 'major', label: 'Major Release', description: 'Breaking changes, new architecture', color: 'red' },
  { value: 'minor', label: 'Minor Release', description: 'New features, backward compatible', color: 'blue' },
  { value: 'patch', label: 'Patch Release', description: 'Bug fixes only', color: 'green' },
  { value: 'beta', label: 'Beta Release', description: 'Pre-release testing version', color: 'yellow' },
  { value: 'alpha', label: 'Alpha Release', description: 'Early testing version', color: 'orange' },
] as const;

// Release status options
export const releaseStatusOptions = [
  { value: 'alpha', label: 'Alpha', description: 'Early development, unstable', color: 'orange' },
  { value: 'beta', label: 'Beta', description: 'Feature complete, testing', color: 'yellow' },
  { value: 'stable', label: 'Stable', description: 'Production ready', color: 'green' },
  { value: 'deprecated', label: 'Deprecated', description: 'No longer supported', color: 'gray' },
] as const;

// Changelog category labels
export const changelogLabels = {
  features_added: 'Features Added',
  bugs_fixed: 'Bugs Fixed',
  improvements: 'Improvements',
  breaking_changes: 'Breaking Changes',
} as const;

// Semantic versioning validation regex
export const SEMVER_REGEX = /^\d+\.\d+\.\d+(-[a-zA-Z0-9.-]+)?(\+[a-zA-Z0-9.-]+)?$/;
