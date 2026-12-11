import type { VendorWithMedia } from '../utils/vendor-media-stub';
import type { RealCategory } from './categories';
import type { Vendor } from './vendor';

/**
 * What a category card reads of each vendor: its key, its name and its logo (`VendorIcon`). A host hands over only
 * these: a whole vendor row is serialized into the page's data (the OpenMSP home page sent 56 full rows, 1.3 MB).
 */
export type CategoryCartVendor = Pick<Vendor, 'id' | 'title'> & VendorWithMedia;

export interface CategoryCardProps {
  category: {
    id: string;
    name: string;
    slug: string;
    description?: string;
    icon_url?: string;
    iconUrls: string[];
    subcategory_count?: number;
    categoryCount?: number;
    productCount?: number;
  };
  vendorCount?: number;
  subcategoryCount?: number;
  index?: number;
  className?: string;
}

export interface RealCategoryCardProps {
  category: {
    id: string;
    name: string;
    slug: string;
    description?: string;
    icon_url?: string;
  };
  vendorCount?: number;
  subcategoryCount?: number;
  vendors?: CategoryCartVendor[];
  isLoading?: boolean;
  /**
   * The vendors the host reads for the card's strip (its fetch limit): the vendor icons the loading card draws.
   * Default `CATEGORIES_CART_SKELETON_VENDORS`.
   */
  vendorLimit?: number;
  isLoadingVendorCount?: boolean;
  isLoadingSubcategoryCount?: boolean;
  className?: string;
}

export interface CategoryData {
  data: RealCategory[];
  isLoading: boolean;
  /** Whatever the fetch layer threw — narrow at the point of display. */
  error: unknown;
  vendors: Vendor[];
  loading: boolean;
}
