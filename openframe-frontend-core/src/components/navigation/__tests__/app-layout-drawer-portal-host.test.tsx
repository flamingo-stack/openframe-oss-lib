import { render, screen } from '@testing-library/react';
import type { ReactNode } from 'react';
import { describe, expect, it } from 'vitest';
import { Popover, PopoverContent, PopoverTrigger } from '../../popover';
import { CollisionBoundaryContext, useCollisionBoundary } from '../../ui/portal-container';
import { AppLayoutDrawer, AppLayoutDrawerContent } from '../app-layout-drawer';

function renderInDrawer(children: ReactNode) {
  const container = document.createElement('div');
  document.body.appendChild(container);
  render(
    <AppLayoutDrawer open>
      <AppLayoutDrawerContent container={container} aria-label="Panel" aria-describedby={undefined}>
        {children}
      </AppLayoutDrawerContent>
    </AppLayoutDrawer>,
  );
}

// The in-layout drawer stacks at `z-[103]`; a popup portalled to <body> sits at `z-50`, under its panel: it opens,
// and nobody sees it.
describe('AppLayoutDrawer portal host', () => {
  it('portals a popup opened inside into the drawer, outside its clipping panel', async () => {
    renderInDrawer(
      <section aria-label="Drawer body">
        <Popover open>
          <PopoverTrigger>Open</PopoverTrigger>
          <PopoverContent>Popup</PopoverContent>
        </Popover>
      </section>,
    );

    const popup = await screen.findByText('Popup');
    const drawer = screen.getByRole('dialog', { name: 'Panel' });
    expect(drawer).toContainElement(popup);
    expect(screen.getByRole('region', { name: 'Drawer body' })).not.toContainElement(popup);
  });

  it('drops a collision boundary published around it', () => {
    function Boundary() {
      return <p>{useCollisionBoundary() === null ? 'viewport' : 'surface'}</p>;
    }
    render(
      <CollisionBoundaryContext.Provider value={document.createElement('div')}>
        <AppLayoutDrawer open>
          <AppLayoutDrawerContent container={document.body} aria-label="Panel" aria-describedby={undefined}>
            <Boundary />
          </AppLayoutDrawerContent>
        </AppLayoutDrawer>
      </CollisionBoundaryContext.Provider>,
    );

    expect(screen.getByText('viewport')).toBeInTheDocument();
  });
});
