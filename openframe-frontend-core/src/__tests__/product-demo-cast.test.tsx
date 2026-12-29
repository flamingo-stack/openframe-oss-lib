import { render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import {
  type ProductDemoCast,
  ProductDemoCastProvider,
  type ProductDemoCompany,
  resolveProductDemoCast,
} from '../components/product-demo/cast';
import { buildCloudTenantsFixture } from '../components/product-demo/fixtures/cloud-tenants';
import { buildDevicesFixture } from '../components/product-demo/fixtures/devices';
import { buildLogsFixture } from '../components/product-demo/fixtures/logs';
import { buildRemoteSessionFixture } from '../components/product-demo/fixtures/remote-session';
import { buildScriptsFixture } from '../components/product-demo/fixtures/scripts';
import { DEMO_FLEET_SEARCH_ROWS } from '../components/product-demo/fixtures/shared';
import { buildTicketsBoardFixture } from '../components/product-demo/fixtures/tickets-board';
import { ProductScreen } from '../components/product-demo/product-screen';
import { PRODUCT_SCREEN_KEYS } from '../components/product-demo/screen-keys';

const FIRST_NAMES = ['Hye-jin', 'Constance', 'Zoë', 'Ana', 'Bartholomew'];
const companies: ProductDemoCompany[] = Array.from({ length: 40 }, (_, n) => ({
  name: `Company ${n}`,
  domain: `company${n}.example`,
  logoUrl: `https://pictures.example/${n}.png`,
  user: { name: `${FIRST_NAMES[n % FIRST_NAMES.length]} User${n}` },
  technician: { name: `Tech Person${n}` },
}));
const cast = { companies };
const seats = [0, 1, 2, 3, 4, 5] as const;

describe('the cast of a product screen', () => {
  it('gives each screen six different customers, and no two screens the same ones in the same places', () => {
    const drawn = PRODUCT_SCREEN_KEYS.map(key =>
      seats.map(seat => resolveProductDemoCast(key, cast).organization(seat).name),
    );
    for (const names of drawn) expect(new Set(names).size).toBe(seats.length);
    expect(new Set(drawn.map(names => names.join())).size).toBe(PRODUCT_SCREEN_KEYS.length);
  });

  it('names a device after who uses it at that customer, in a name Windows accepts', () => {
    for (const key of PRODUCT_SCREEN_KEYS) {
      const { device } = resolveProductDemoCast(key, cast);
      for (const laptop of ['laptop0', 'laptop1', 'laptop2', 'mac3', 'laptop4'] as const) {
        const { hostname, organization } = device(laptop);
        const first = organization.user.firstName
          .normalize('NFD')
          .replace(/[^a-z]/gi, '')
          .toUpperCase();
        expect(hostname.startsWith(`${first}-`)).toBe(true);
      }
      for (const place of ['frontDesk', 'reception', 'office', 'server', 'laptop0', 'laptop1'] as const)
        expect(device(place).hostname).toMatch(/^(?=.{1,15}$)[A-Z0-9]+(-[A-Z0-9]+)+$/);
    }
  });

  it('gives a laptop a real computer’s name whatever its user is called', () => {
    const named = (name: string) =>
      resolveProductDemoCast('devices', { companies: companies.map(company => ({ ...company, user: { name } })) });
    expect(named('Юрій Коваль').device('laptop0').hostname).toMatch(/^LAPTOP-[A-Z0-9]+$/);
    for (const key of ['laptop0', 'laptop1', 'mac3'] as const)
      expect(named('Maximiliana-Alexandra Webb').device(key).hostname).toMatch(/^MAXIMILIANA-.{2,3}$/);
  });

  it('draws the same devices again for the same company, and others for another', () => {
    const names = (from: ProductDemoCompany[]) =>
      buildDevicesFixture(resolveProductDemoCast('devices', { companies: from })).devices.map(
        ({ hostname }) => hostname,
      );
    expect(names(companies)).toEqual(names(companies));
    expect(names(companies)).not.toEqual(names([...companies].reverse()));
  });
});

describe('what one screen says belongs together', () => {
  it('logs: the open entry, its card and its text are one person at one customer', () => {
    const drawn = resolveProductDemoCast('logs', cast);
    const { hostname, organization } = drawn.device('laptop1');
    const { selected, selectedDevice, selectedDetails, entries, facets } = buildLogsFixture(drawn);
    expect(selected.device).toEqual({ name: hostname, organization: organization.name });
    expect(selectedDevice.device).toMatchObject({ name: hostname, organization: organization.name });
    expect(selectedDetails).toContain(`${organization.user.name} signed in on ${hostname}`);
    const offered = facets.organizations?.map(({ label }) => label);
    expect(new Set(entries.map(({ device }) => device?.organization))).toEqual(new Set(offered));
  });

  it('tickets: the ticket that names a person is about their device, at their company', () => {
    const drawn = resolveProductDemoCast('tickets-board', cast);
    const { hostname, organization } = drawn.device('mac3');
    const tickets = buildTicketsBoardFixture(drawn).flatMap(column => column.tickets);
    expect(tickets.find(({ title }) => title === `Acrobat Pro for ${organization.user.firstName}`)).toMatchObject({
      deviceHostnames: [hostname],
      organizationName: organization.name,
    });
  });

  it('remote session: who writes in the chat works where the device is', () => {
    const drawn = resolveProductDemoCast('remote-session', cast);
    const { hostname, organization } = drawn.device('frontDesk');
    const { view, chat } = buildRemoteSessionFixture(drawn);
    expect(view).toMatchObject({ deviceName: hostname, organizationName: organization.name });
    expect(
      chat.messages.filter(({ author }) => author === 'user').every(({ name }) => name === organization.user.name),
    ).toBe(true);
  });

  it('scripts: who approved the script started every run, and the test ran on the device the conversation names', () => {
    const { script, executions } = buildScriptsFixture(resolveProductDemoCast('scripts', cast));
    expect(new Set(executions.map(({ initiator }) => initiator?.name))).toEqual(new Set([script.provenance.approver]));
    expect(executions.filter(({ source }) => source === 'AI_ASSISTANT').map(({ machineName }) => machineName)).toEqual([
      'RECEPTION-01',
    ]);
  });

  it('who asks beside a screen is in it: the technician who approved the script, or the user in the session', () => {
    const scripts = resolveProductDemoCast('scripts', cast);
    expect(scripts.asker(true).name).toBe(buildScriptsFixture(scripts).script.provenance.approver);
    const session = resolveProductDemoCast('remote-session', cast);
    expect(buildRemoteSessionFixture(session).chat.messages.map(({ name }) => name)).toContain(
      session.asker(false).name,
    );
  });

  it('cloud tenants: six customers, each with its own address and logo', () => {
    const { rows } = buildCloudTenantsFixture(resolveProductDemoCast('cloud-tenants', cast));
    expect(new Set(rows.map(({ name }) => name)).size).toBe(6);
    for (const row of rows) {
      const company = companies.find(({ name }) => name === row.name);
      expect([row.domain, row.customer?.imageUrl]).toEqual([company?.domain, company?.logoUrl]);
    }
  });
});

describe('a screen with nobody to play it', () => {
  const page = (drawn: ProductDemoCast | null) => (
    <ProductDemoCastProvider cast={drawn}>
      <ProductScreen screen="devices" />
    </ProductDemoCastProvider>
  );
  const { hostname } = resolveProductDemoCast('devices', cast).device('frontDesk');

  it.each([
    ['the host is still drawing', null],
    ['the host has fewer companies than a screen needs', { companies: companies.slice(0, 7) }],
  ])('keeps its loading state and names nobody while %s, then draws the cast', async (_, before) => {
    const view = render(page(before));
    await new Promise(resolve => setTimeout(resolve, 50));
    expect(screen.queryByText(/^FRONTDESK-/)).toBeNull();
    expect(screen.queryByText(/^Company /)).toBeNull();
    view.rerender(page(cast));
    await waitFor(() => expect(screen.getAllByText(hostname).length).toBeGreaterThan(0));
    expect(screen.getAllByText(/-(T14|XPS|X1|SURFACE|THINKPAD|LT\d\d|0\d)$/).length).toBeGreaterThanOrEqual(
      DEMO_FLEET_SEARCH_ROWS,
    );
  });
});
