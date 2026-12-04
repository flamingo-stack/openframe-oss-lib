import { BRAND_NAME } from '../utils/platform-identity';
import type { EntityPlatformAssoc } from './entity-platform';
// Announcement system TypeScript types
import type { LegacyPlatform, PlatformFilter } from './platform';

/**
 * Where an announcement bar is drawn: `web` is any browser (a website, a web app, a sign-in
 * page), `desktop` and `mobile` are the desktop and phone apps. Not a platform: platforms are
 * the brands an announcement belongs to (`announcement_platforms`).
 */
export const ANNOUNCEMENT_SURFACES = ['web', 'desktop', 'mobile'] as const;
export type AnnouncementSurface = (typeof ANNOUNCEMENT_SURFACES)[number];

// Database Models
export interface Announcement {
  id: string;
  title: string;
  description: string;
  background_color: string;
  icon_name?: string;
  icon_url?: string;
  /** Extra props for the main bar/icon */
  icon_props?: Record<string, unknown>;
  /** Hydrated entity_platforms associations (featured-first) — what the hub
   *  DAL's attachPlatformsToRow(s) emits. No singular platform/platform_id. */
  announcement_platforms?: EntityPlatformAssoc[];
  is_active: boolean;
  /** A one-line form of the title for tight spots (a hero's news pill). */
  short_title?: string | null;
  /** Path patterns the bar is NOT shown on (regular expressions matched against the whole path): the page shows the news itself. */
  excluded_paths?: string[] | null;
  /** The surfaces the bar is shown on. Null or empty: every surface. */
  surfaces?: AnnouncementSurface[] | null;
  // CTA (Call-To-Action) fields
  cta_enabled?: boolean;
  cta_text?: string;
  cta_icon_name?: string;
  cta_show_icon?: boolean;
  cta_url?: string;
  cta_target?: '_self' | '_blank';
  // Custom CTA button colors (hex codes like #FFFFFF). Optional.
  cta_button_background_color?: string | null;
  cta_button_text_color?: string | null;
  /** Additional props to spread onto the CTA icon component */
  cta_icon_props?: Record<string, unknown>;
  created_at: string;
  updated_at: string;
  created_by?: string;
  created_by_user?: {
    id: string;
    email: string;
    full_name?: string;
  };
  announcement_assets?: AnnouncementAsset[];
}

export interface AnnouncementAsset {
  id: string;
  announcement_id: string;
  file_name: string;
  file_url: string;
  file_size: number;
  mime_type: string;
  upload_path: string;
  created_at: string;
}

// API Request/Response Types
export interface CreateAnnouncementData {
  title: string;
  description: string;
  background_color: string;
  icon_name?: string;
  icon_url?: string;
  /** Extra props for the main bar/icon */
  icon_props?: Record<string, unknown>;
  platforms?: string[]; // entity_platforms set (multi-select)
  is_active?: boolean;
  /** A one-line form of the title for tight spots (a hero's news pill). */
  short_title?: string | null;
  /** Paths the bar is not shown on (exact match). */
  excluded_paths?: string[];
  /** The surfaces the bar is shown on. Empty: every surface. */
  surfaces?: AnnouncementSurface[];
  // CTA (Call-To-Action) fields
  cta_enabled?: boolean;
  cta_text?: string;
  cta_icon_name?: string;
  cta_show_icon?: boolean;
  cta_url?: string;
  cta_target?: '_self' | '_blank';
  cta_button_background_color?: string;
  cta_button_text_color?: string;
  cta_icon_props?: Record<string, unknown>;
  created_by: string;
}

export interface UpdateAnnouncementData {
  title?: string;
  description?: string;
  background_color?: string;
  icon_name?: string;
  icon_url?: string;
  /** Extra props for the main bar/icon */
  icon_props?: Record<string, unknown>;
  platforms?: string[]; // entity_platforms set (multi-select)
  is_active?: boolean;
  /** A one-line form of the title for tight spots (a hero's news pill). */
  short_title?: string | null;
  /** Paths the bar is not shown on (exact match). */
  excluded_paths?: string[];
  /** The surfaces the bar is shown on. Empty: every surface. */
  surfaces?: AnnouncementSurface[];
  // CTA (Call-To-Action) fields
  cta_enabled?: boolean;
  cta_text?: string;
  cta_icon_name?: string;
  cta_show_icon?: boolean;
  cta_url?: string;
  cta_target?: '_self' | '_blank';
  cta_button_background_color?: string;
  cta_button_text_color?: string;
  cta_icon_props?: Record<string, unknown>;
}

export interface AnnouncementListResponse {
  announcements: Announcement[];
  pagination: {
    page: number;
    page_size: number;
    total_count: number;
    total_pages: number;
  };
  filters?: {
    platform?: LegacyPlatform;
    is_active?: boolean;
  };
}

/**
 * Wire shape of GET /api/announcements/active — the single typed home for the
 * `{ announcement }` envelope (hub route return + AnnouncementBar's
 * useSelfFetch generic). `null` when no active announcement exists.
 */
export interface AnnouncementResponse {
  announcement: Announcement | null;
}

/**
 * Default CTA button colors — one home for the pair the DAL create/update
 * defaults and the admin form both reference. Announcement colors are
 * admin-chosen data (not ODS-token surfaces) by design.
 */
/** The icon of an announcement that names none: the bar, the admin form and its preview all read it. */
export const ANNOUNCEMENT_DEFAULT_ICON = 'openframe-logo';

export const ANNOUNCEMENT_CTA_DEFAULTS = {
  background: '#1A1A1A',
  text: '#FAFAFA',
} as const;

// Form Data Types
export interface AnnouncementFormData {
  title: string;
  description: string;
  background_color: string;
  icon_name: string;
  icon_url?: string;
  platforms: string[]; // entity_platforms set (multi-select; no single platform_id)
  is_active: boolean;
  // CTA (Call-To-Action) fields
  cta_enabled: boolean;
  cta_text: string;
  cta_icon_name: string;
  cta_show_icon: boolean;
  cta_url: string;
  cta_target: '_self' | '_blank';
  // New CTA button custom colors
  cta_button_background_color?: string;
  cta_button_text_color?: string;
  cta_icon_props?: string; // JSON string in form
  /** Extra props for the main bar/icon */
  icon_props?: string;
  /** A one-line form of the title for tight spots (a hero's news pill). */
  short_title?: string;
  /** Paths the bar is not shown on, as the form holds them. */
  excluded_paths?: string[];
  /** The ticked surfaces. Never empty in a form: stored empty means every surface. */
  surfaces?: AnnouncementSurface[];
}

// API Query Parameters
export interface GetAnnouncementsOptions {
  platform?: PlatformFilter; // Changed from Platform to PlatformFilter to include 'all'
  is_active?: boolean;
  page?: number;
  pageSize?: number;
  sortBy?: 'created_at' | 'updated_at' | 'title';
  sortOrder?: 'asc' | 'desc';
}

// File Upload Types
export interface IconUploadResponse {
  success: boolean;
  file_url?: string;
  file_name?: string;
  file_size?: number;
  error?: string;
}

export interface IconUploadData {
  file: File;
  announcement_id?: string;
}

// Available SVG Icons (extend as needed)
export interface AvailableSvgIcon {
  name: string;
  display_name: string;
  component_name: string;
}

// Error Types
export interface AnnouncementError {
  code: string;
  message: string;
  details?: string;
}

// Validation Types
export interface AnnouncementValidation {
  title: {
    required: boolean;
    minLength: number;
    maxLength: number;
  };
  description: {
    required: boolean;
    minLength: number;
    maxLength: number;
  };
  background_color: {
    required: boolean;
    pattern: RegExp;
  };
  icon_name: {
    required: boolean;
    validOptions: string[];
  };
  platform: {
    required: boolean;
    validOptions: LegacyPlatform[];
  };
}

// Component Props Types
export interface AnnouncementBarProps {
  /**
   * SSR mode seed. `null` = the server resolved "nothing to show" (no active
   * announcement, or dismissed via cookie) — seeds the fetch hook and skips
   * the mount fetch. Absent (`undefined`) = client-only mode: the bar
   * self-fetches on mount from the EndpointsRuntime provider's
   * `announcementsUrl` (see react-embedding-example — no per-component URL
   * or platform knobs; the server resolves its own platform via
   * currentPlatform()).
   */
  initialAnnouncement?: Announcement | null;
  /**
   * Render-only mode for the admin live preview: no fetch/revalidation, inert
   * dismiss button, and no storage side effects (never writes dismissal
   * cookies or touches localStorage).
   */
  previewMode?: boolean;
  /**
   * When false, the dismiss (X) button is not rendered — the bar can only
   * disappear by deactivating the announcement. Default true.
   */
  dismissible?: boolean;
  /**
   * The surface this bar is drawn on, matched against the announcement's
   * `surfaces`: an announcement that lists others stays collapsed here. Only
   * the host knows it (a browser, or which app shell). Default `'web'`.
   */
  surface?: AnnouncementSurface;
  className?: string;
  /**
   * Told whether the bar is showing (expanded) on mount and on every change: an announcement arriving, being
   * dismissed, deactivated, or excluded on this path. A host whose single top-bar slot gives way to the announcement
   * uses it to draw its own bar while this one has nothing to show. Never called in preview mode with anything but
   * the preview's own state.
   */
  onExpandedChange?: (expanded: boolean) => void;
}

export interface AnnouncementFormProps {
  announcement?: Announcement;
  onSubmit: (data: AnnouncementFormData) => Promise<void>;
  onCancel: () => void;
  isLoading?: boolean;
  availableIcons: AvailableSvgIcon[];
}

export interface AnnouncementListProps {
  announcements: Announcement[];
  onEdit: (announcement: Announcement) => void;
  onDelete: (announcementId: string) => void;
  onToggleActive: (announcementId: string, isActive: boolean) => void;
  isLoading?: boolean;
}

// Database Utility Types
export interface AnnouncementFilters {
  platform?: LegacyPlatform;
  is_active?: boolean;
  created_by?: string;
  search?: string;
}

export interface AnnouncementSortOptions {
  field: 'created_at' | 'updated_at' | 'title' | 'platform';
  direction: 'asc' | 'desc';
}

// SVG Icon Type
export interface SvgIcon {
  name: string;
  label: string;
  /** Optional pre-resolved glyph component. Every registry below (and every
   *  known consumer) passes `null` and renders by `name` through the shared
   *  icon resolver — the slot is kept for callers that carry a component. */
  component: React.ComponentType<React.SVGProps<SVGSVGElement>> | null;
}

// Platform display configuration
// PLATFORM_CONFIGS removed - all platform data now comes from database via getPlatformsConfig()

// Available SVG icons configuration
export const AVAILABLE_SVG_ICONS: SvgIcon[] = [
  // OpenFrame Logo Options
  { name: 'openframe-logo', label: 'OpenFrame Logo', component: null },

  // Platform Logos
  { name: 'openmsp-logo', label: 'OpenMSP Logo', component: null },
  { name: 'flamingo-logo', label: `${BRAND_NAME} Logo`, component: null },

  // Lucide Icons
  { name: 'megaphone', label: 'Megaphone', component: null },
  { name: 'bell', label: 'Bell', component: null },
  { name: 'info', label: 'Information', component: null },
  { name: 'star', label: 'Star', component: null },
  { name: 'rocket', label: 'Rocket', component: null },
  { name: 'package', label: 'Package', component: null },
];
