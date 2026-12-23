import { render } from '@testing-library/react';
import type { ReactNode } from 'react';
import { describe, expect, it } from 'vitest';

import { PageRecord, currentPageRecord } from '../page-record';

function Layout({ children, tenant = 'Acme' }: { children: ReactNode; tenant?: string | null }) {
  return (
    <>
      <PageRecord uri="record://tenant/t1" name={tenant} />
      {children}
    </>
  );
}

describe('PageRecord: the page in front', () => {
  it('is the page drawn after its layout, when both state a record in one commit', () => {
    const view = render(
      <Layout>
        <PageRecord uri="record://device/d1" name="ACME-LT-042" />
      </Layout>,
    );
    expect(currentPageRecord()).toEqual({ uri: 'record://device/d1', name: 'ACME-LT-042' });
    view.unmount();
    expect(currentPageRecord()).toBeNull();
  });

  it('stays the page in front when a record behind it is renamed', () => {
    const view = render(
      <Layout tenant={null}>
        <PageRecord uri="record://device/d1" name="ACME-LT-042" />
      </Layout>,
    );
    view.rerender(
      <Layout tenant="Acme">
        <PageRecord uri="record://device/d1" name="ACME-LT-042" />
      </Layout>,
    );
    expect(currentPageRecord()).toEqual({ uri: 'record://device/d1', name: 'ACME-LT-042' });
    view.rerender(
      <Layout tenant="Acme">
        <PageRecord uri="record://device/d1" name="ACME-LT-043" />
      </Layout>,
    );
    expect(currentPageRecord()).toEqual({ uri: 'record://device/d1', name: 'ACME-LT-043' });
    view.unmount();
  });

  it('is the newest page mounted', () => {
    const { unmount: leaveFirst } = render(<PageRecord uri="record://device/d1" />);
    const { unmount: leaveSecond } = render(<PageRecord uri="record://device/d2" />);
    expect(currentPageRecord()?.uri).toBe('record://device/d2');
    leaveSecond();
    expect(currentPageRecord()?.uri).toBe('record://device/d1');
    leaveFirst();
  });
});
