import type { ProductDemoCompany } from '../cast';

const company = (name: string, domain: string, user: string, technician: string): ProductDemoCompany => ({
  name,
  domain,
  user: { name: user },
  technician: { name: technician },
});

/** Who plays the screens when the host draws nobody (Storybook, a failed read): invented companies, shown with initials. */
export const WRITTEN_COMPANIES: readonly ProductDemoCompany[] = [
  company('Acme Logistics', 'acmelogistics.example', 'Jen Park', 'Theo Marsh'),
  company('Northbridge Legal', 'northbridgelegal.example', 'Sam Okafor', 'Owen Farrow'),
  company('Harbor Dental', 'harbordental.example', 'Leo Martin', 'Colin Drayle'),
  company('Brightline Accounting', 'brightlineaccounting.example', 'Maya Lopez', 'Dev Chandran'),
  company('Oakview Realty', 'oakviewrealty.example', 'Priya Shah', 'Hanna Strand'),
  company('Linea Architects', 'lineaarchitects.example', 'Yuki Tanabe', 'Pablo Ferrand'),
  company('Riverside Medical', 'riversidemedical.example', 'Julian Abara', 'Dana Reyes'),
  company('Westside Auto', 'westsideauto.example', 'Rosa Delmonte', 'Alex Reed'),
];
