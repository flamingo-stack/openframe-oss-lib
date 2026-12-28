'use client';

import { createContext, type ReactNode, useContext, useMemo } from 'react';
import { personFirstName, personInitials } from '../../utils/format';
import {
  DEMO_COMPANIES_PER_SCREEN,
  DEMO_CUSTOMER_SEATS,
  DEMO_DEVICES,
  type DemoCustomerSeat,
  type DemoDeviceKey,
  type DemoTechnicianSeat,
} from './fixtures/shared';
import { WRITTEN_COMPANIES } from './fixtures/written-cast';
import { PRODUCT_SCREEN_KEYS, type ProductScreenKey } from './screen-keys';

export interface ProductDemoPerson {
  name: string;
  /** Absent: the product draws the person's initials. */
  avatarUrl?: string | null;
}

/** An invented company a screen can show: who uses its computers and who looks after them. */
export interface ProductDemoCompany {
  name: string;
  domain: string;
  /** Absent: the product draws the company's initials. */
  logoUrl?: string | null;
  user: ProductDemoPerson;
  technician: ProductDemoPerson;
}

/**
 * Who plays the product screens. The host draws the companies in any order it likes (at random, per visit) and each
 * screen takes its own from the list, so a screen's customers, people and devices always belong together, and two
 * screens show different ones. Too few companies for one screen: the library's own play it.
 */
export interface ProductDemoCast {
  companies: readonly ProductDemoCompany[];
}

export interface DemoPerson {
  id: string;
  name: string;
  firstName: string;
  initials: string;
  avatarUrl?: string;
}

export interface DemoOrganization {
  id: string;
  name: string;
  domain: string;
  logoUrl?: string;
  /** Who uses its computers. */
  user: DemoPerson;
}

export interface DemoDevice {
  id: string;
  hostname: string;
  os: (typeof DEMO_DEVICES)[DemoDeviceKey]['os'];
  organization: DemoOrganization;
}

/** One screen's cast, which its fixture is built from. */
export interface DemoCast {
  organization: (seat: DemoCustomerSeat) => DemoOrganization;
  technician: (seat: DemoTechnicianSeat) => DemoPerson;
  device: (key: DemoDeviceKey) => DemoDevice;
  /** Who asks the assistant for what the screen shows, for a page that tells the request beside it: a technician, or a customer's user. */
  asker: (staff: boolean) => DemoPerson;
}

/** How far along the list the next screen starts: fewer than a screen needs, so screens that share companies seat them differently. */
const NEXT_SCREEN = DEMO_COMPANIES_PER_SCREEN - 1;
/** The longest name a Windows computer can have. */
const HOSTNAME_MAX = 15;

function companiesOf(screen: ProductScreenKey, cast?: ProductDemoCast | null): readonly ProductDemoCompany[] {
  const drawn = cast?.companies ?? [];
  if (drawn.length < DEMO_COMPANIES_PER_SCREEN) return WRITTEN_COMPANIES;
  const start = PRODUCT_SCREEN_KEYS.indexOf(screen) * NEXT_SCREEN;
  return Array.from({ length: DEMO_COMPANIES_PER_SCREEN }, (_, seat) => drawn[(start + seat) % drawn.length]);
}

const personOf = (id: string, { name, avatarUrl }: ProductDemoPerson): DemoPerson => ({
  id,
  name,
  firstName: personFirstName(name, name),
  initials: personInitials(name),
  avatarUrl: avatarUrl ?? undefined,
});

/** One of `options`, the same one every time for the same `key`: a drawn company brings its devices with it, and no render draws again. */
function pickFor<T>(key: string, options: readonly T[]): T {
  let hash = 0;
  for (const letter of key) hash = (hash * 31 + letter.charCodeAt(0)) >>> 0;
  return options[hash % options.length];
}

/**
 * A first name as a computer's name spells it: "Hye-jin" is HYEJIN, "Zoë" is ZOE. Cut to the room a three-letter model
 * leaves; a name with no Latin letter gives a plain LAPTOP.
 */
const hostnamePart = (name: string) =>
  name
    .normalize('NFD')
    .replace(/[^a-z0-9]/gi, '')
    .toUpperCase()
    .slice(0, HOSTNAME_MAX - '-T14'.length) || 'LAPTOP';

function deviceOf(key: DemoDeviceKey, organization: DemoOrganization): DemoDevice {
  const place = DEMO_DEVICES[key];
  const whose =
    'places' in place ? pickFor(organization.name, place.places) : hostnamePart(organization.user.firstName);
  const fitting = place.models.filter(model => `${whose}-${model}`.length <= HOSTNAME_MAX);
  const model = pickFor(`${organization.domain}:${key}`, fitting.length > 0 ? fitting : place.models);
  return { id: `device-${key}`, hostname: `${whose}-${model}`, os: place.os, organization };
}

/** The cast of one screen: the host's companies, or the library's own without them. */
export function resolveProductDemoCast(screen: ProductScreenKey, cast?: ProductDemoCast | null): DemoCast {
  const companies = companiesOf(screen, cast);
  const organization = (seat: DemoCustomerSeat): DemoOrganization => {
    const { name, domain, logoUrl, user } = companies[seat];
    return { id: `org-${seat}`, name, domain, logoUrl: logoUrl ?? undefined, user: personOf(`user-${seat}`, user) };
  };
  const technician = (seat: DemoTechnicianSeat) =>
    personOf(`technician-${seat}`, companies[DEMO_CUSTOMER_SEATS + seat].technician);
  const device = (key: DemoDeviceKey) => deviceOf(key, organization(DEMO_DEVICES[key].customer));
  return {
    organization,
    technician,
    device,
    asker: staff => (staff ? technician(1) : device('frontDesk').organization.user),
  };
}

interface ProductDemoCastState {
  cast: ProductDemoCast | null;
  loading: boolean;
}

const ProductDemoCastContext = createContext<ProductDemoCastState>({ cast: null, loading: false });

/**
 * Gives every product screen under it the host's cast. Mount it once around the screens of a page. While `loading` the
 * screens keep their loading state, so no visitor sees one company replaced by another. A screen outside it is played by
 * the library's own companies.
 */
export function ProductDemoCastProvider({
  cast,
  loading = false,
  children,
}: {
  cast: ProductDemoCast | null;
  loading?: boolean;
  children: ReactNode;
}) {
  const state = useMemo(() => ({ cast, loading }), [cast, loading]);
  return <ProductDemoCastContext.Provider value={state}>{children}</ProductDemoCastContext.Provider>;
}

/** Every screen's cast, for what a page says beside its screens, and whether the host is still drawing it. */
export function useProductDemoCasts(): { castOf: (screen: ProductScreenKey) => DemoCast; loading: boolean } {
  const { cast, loading } = useContext(ProductDemoCastContext);
  return useMemo(
    () => ({ castOf: (screen: ProductScreenKey) => resolveProductDemoCast(screen, cast), loading }),
    [cast, loading],
  );
}

/** The cast of this screen, for its fixture; stable while the host's cast is. */
export function useProductDemoCast(screen: ProductScreenKey): DemoCast {
  const { castOf } = useProductDemoCasts();
  return useMemo(() => castOf(screen), [castOf, screen]);
}
