import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import { ProductScreen } from '../components/product-demo';
import { WithDemoCast } from '../components/product-demo/__fixtures__/demo-cast';
import type { ProductScreenKey } from '../components/product-demo/screen-keys';
import { AppWindowFrame } from '../components/ui/app-window-frame';

/**
 * A product screen in an app window, as a product page's hero draws it (multi-platform-hub `openframe-hero.tsx`): the
 * full screen scaled to the window while its text is readable, else the narrow rendering (`ProductScreenFrame` decides).
 * The Devices screen draws the grid table where it is scaled, and the product's phone rows (device and status) unscaled.
 */
function HeroWindow({ screen }: { screen: ProductScreenKey }) {
  return (
    <AppWindowFrame title="OpenFrame" className="h-[560px] w-full" bodyClassName="relative">
      <ProductScreen screen={screen} height={520} appType="openframe" />
    </AppWindowFrame>
  );
}

const meta = {
  title: 'Product demo/Hero window',
  component: HeroWindow,
  parameters: { layout: 'padded' },
  decorators: [
    Story => (
      <WithDemoCast>
        <Story />
      </WithDemoCast>
    ),
    Story => (
      <div className="bg-ods-bg p-[var(--spacing-system-lf)]">
        <Story />
      </div>
    ),
  ],
} satisfies Meta<typeof HeroWindow>;

export default meta;
type Story = StoryObj<typeof meta>;

/** The Devices screen, the OpenFrame page hero's. */
export const Devices: Story = { args: { screen: 'devices' } };
