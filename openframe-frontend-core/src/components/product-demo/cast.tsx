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
 * screens show different ones. It needs `DEMO_COMPANIES_PER_SCREEN` companies at least; more of them, and more screens differ.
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

/** The companies of one screen, from the list the host drew. */
function companiesOf(screen: ProductScreenKey, { companies }: ProductDemoCast): readonly ProductDemoCompany[] {
  const start = PRODUCT_SCREEN_KEYS.indexOf(screen) * NEXT_SCREEN;
  return Array.from({ length: DEMO_COMPANIES_PER_SCREEN }, (_, seat) => companies[(start + seat) % companies.length]);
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

/** The cast of one screen. */
export function resolveProductDemoCast(screen: ProductScreenKey, cast: ProductDemoCast): DemoCast {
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

const ProductDemoCastContext = createContext<ProductDemoCast | null>(null);

/**
 * Gives every product screen under it the host's cast. Mount it once around the screens of a page. With no cast yet
 * (`null`, or too few companies for a screen) the screens keep their loading state: the library names nobody itself, and
 * no visitor sees one company replaced by another.
 */
export function ProductDemoCastProvider({ cast, children }: { cast: ProductDemoCast | null; children: ReactNode }) {
  return <ProductDemoCastContext.Provider value={cast}>{children}</ProductDemoCastContext.Provider>;
}

/** The cast of each screen, for what a page says beside its screens; null until the host has drawn it. */
export function useProductDemoCasts(): ((screen: ProductScreenKey) => DemoCast) | null {
  const cast = useContext(ProductDemoCastContext);
  return useMemo(
    () =>
      cast && cast.companies.length >= DEMO_COMPANIES_PER_SCREEN
        ? (screen: ProductScreenKey) => resolveProductDemoCast(screen, cast)
        : null,
    [cast],
  );
}

/** The cast of this screen, for its fixture; stable while the host's cast is. `ProductScreen` draws a screen only once there is one. */
export function useProductDemoCast(screen: ProductScreenKey): DemoCast {
  const castOf = useProductDemoCasts();
  const cast = useMemo(() => castOf?.(screen), [castOf, screen]);
  if (!cast) throw new Error('A product screen needs a cast: mount ProductDemoCastProvider around it.');
  return cast;
}
