/**
 * Who plays the product screens in the tests and in Storybook, where no host draws them. Test support only: no entry of
 * this package exports it, and a page's screens are always played by its host's companies.
 */
import type { ReactNode } from 'react';
import { ProductDemoCastProvider, type ProductDemoCast, type ProductDemoCompany } from '../cast';

const company = (name: string, domain: string, user: string, technician: string): ProductDemoCompany => ({
  name,
  domain,
  user: { name: user },
  technician: { name: technician },
});

export const DEMO_CAST: ProductDemoCast = {
  companies: [
    company('Acme Logistics', 'acmelogistics.example', 'Jen Park', 'Theo Marsh'),
    company('Northbridge Legal', 'northbridgelegal.example', 'Sam Okafor', 'Owen Farrow'),
    company('Harbor Dental', 'harbordental.example', 'Leo Martin', 'Colin Drayle'),
    company('Brightline Accounting', 'brightlineaccounting.example', 'Maya Lopez', 'Dev Chandran'),
    company('Oakview Realty', 'oakviewrealty.example', 'Priya Shah', 'Hanna Strand'),
    company('Linea Architects', 'lineaarchitects.example', 'Yuki Tanabe', 'Pablo Ferrand'),
    company('Riverside Medical', 'riversidemedical.example', 'Julian Abara', 'Dana Reyes'),
    company('Westside Auto', 'westsideauto.example', 'Rosa Delmonte', 'Alex Reed'),
  ],
};

/** A Testing Library `wrapper`, and a Storybook decorator's frame. */
export const WithDemoCast = ({ children }: { children: ReactNode }) => (
  <ProductDemoCastProvider cast={DEMO_CAST}>{children}</ProductDemoCastProvider>
);
