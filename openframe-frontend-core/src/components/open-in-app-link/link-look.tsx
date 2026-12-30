import type { ComponentProps } from 'react';

import { MingoLink } from '../mingo-link';
import { Button } from '../ui/button/button';
import type { OpenInAppLinkProps } from './open-in-app-link';

export function LinkLook({
  look = 'mingo',
  linkProps,
  children,
}: OpenInAppLinkProps & { linkProps: ComponentProps<typeof MingoLink>['linkProps'] }) {
  if (look === 'mingo') return <MingoLink linkProps={linkProps}>{children}</MingoLink>;
  return (
    <Button variant="outline" size="small" linkProps={linkProps}>
      {children}
    </Button>
  );
}
