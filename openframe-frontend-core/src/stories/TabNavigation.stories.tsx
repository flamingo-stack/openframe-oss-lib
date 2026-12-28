import type { Meta, StoryObj } from '@storybook/nextjs-vite';
import {
  Home,
  Settings,
  Users,
  Bell,
  Shield,
  Mail,
  Star,
  Heart,
  Zap,
  Globe,
  Lock,
  Database,
  Cloud,
  Cpu,
  Wifi,
} from 'lucide-react';
import { useState } from 'react';
import { fn } from 'storybook/test';

import { TabNavigation, type TabItem } from '../components/ui/tab-navigation';

const defaultTabs: TabItem[] = [
  { id: 'overview', label: 'Overview', icon: Home },
  { id: 'users', label: 'Users', icon: Users },
  { id: 'settings', label: 'Settings', icon: Settings },
  { id: 'notifications', label: 'Notifications', icon: Bell },
];

const tabsWithIndicators: TabItem[] = [
  { id: 'overview', label: 'Overview', icon: Home, indicator: 'success' },
  { id: 'users', label: 'Users', icon: Users, indicator: 'warning' },
  { id: 'settings', label: 'Settings', icon: Settings },
  { id: 'notifications', label: 'Notifications', icon: Bell, indicator: 'error' },
  { id: 'security', label: 'Security', icon: Shield },
];

const manyTabs: TabItem[] = [
  { id: 'overview', label: 'Overview', icon: Home },
  { id: 'users', label: 'Users', icon: Users },
  { id: 'settings', label: 'Settings', icon: Settings },
  { id: 'notifications', label: 'Notifications', icon: Bell },
  { id: 'security', label: 'Security', icon: Shield },
  { id: 'mail', label: 'Mail', icon: Mail },
  { id: 'favorites', label: 'Favorites', icon: Star },
  { id: 'liked', label: 'Liked', icon: Heart },
  { id: 'performance', label: 'Performance', icon: Zap },
  { id: 'global', label: 'Global', icon: Globe },
  { id: 'permissions', label: 'Permissions', icon: Lock },
  { id: 'database', label: 'Database', icon: Database },
  { id: 'cloud', label: 'Cloud', icon: Cloud },
  { id: 'system', label: 'System', icon: Cpu },
  { id: 'network', label: 'Network', icon: Wifi },
];

const meta = {
  title: 'UI/TabNavigation',
  component: TabNavigation,
  parameters: {
    layout: 'padded',
    nextjs: {
      appDirectory: true,
      navigation: {
        pathname: '/test',
        query: {},
      },
    },
  },
  tags: ['autodocs'],
  argTypes: {
    urlSync: {
      control: 'boolean',
      description: 'Enable URL synchronization for tabs',
    },
    defaultTab: {
      control: 'text',
      description: 'Default active tab id',
    },
    className: {
      control: 'text',
    },
    shadowClassName: {
      control: 'text',
      description: 'Tailwind class for shadow gradient color (e.g. "from-black", "from-red-500")',
    },
  },
} satisfies Meta<typeof TabNavigation>;

export default meta;
type Story = StoryObj<typeof meta>;

/**
 * Controlled mode — tab state managed via `activeTab` and `onTabChange` props.
 */
export const Controlled: Story = {
  render: () => {
    const [active, setActive] = useState('overview');
    return <TabNavigation tabs={defaultTabs} activeTab={active} onTabChange={setActive} />;
  },
  args: { tabs: defaultTabs },
};

/**
 * Controlled mode with children render prop showing active tab content.
 */
export const WithContent: Story = {
  render: () => {
    const [active, setActive] = useState('overview');
    return (
      <TabNavigation tabs={defaultTabs} activeTab={active} onTabChange={setActive}>
        {activeTab => (
          <div style={{ padding: '1.5rem' }}>
            Active tab: <strong>{activeTab}</strong>
          </div>
        )}
      </TabNavigation>
    );
  },
  args: { tabs: defaultTabs },
};

/**
 * Tabs with good, warning and error indicators.
 */
export const WithIndicators: Story = {
  render: () => {
    const [active, setActive] = useState('overview');
    return <TabNavigation tabs={tabsWithIndicators} activeTab={active} onTabChange={setActive} />;
  },
  args: { tabs: tabsWithIndicators },
};

/**
 * URL sync mode — active tab is driven by a URL search param.
 * `@storybook/nextjs-vite` automatically mocks `next/navigation`.
 */
export const UrlSync: Story = {
  args: {
    tabs: defaultTabs,
    urlSync: true,
    defaultTab: 'overview',
    onTabChange: fn(),
  },
  parameters: {
    nextjs: {
      appDirectory: true,
      navigation: {
        pathname: '/test',
        query: { tab: 'users' },
      },
    },
  },
};

/**
 * URL sync with a custom param name.
 */
export const UrlSyncCustomParam: Story = {
  args: {
    tabs: defaultTabs,
    urlSync: { paramName: 'section', replaceState: true },
    defaultTab: 'overview',
    onTabChange: fn(),
  },
  parameters: {
    nextjs: {
      appDirectory: true,
      navigation: {
        pathname: '/test',
        query: { section: 'settings' },
      },
    },
  },
};

/**
 * Only two tabs.
 */
export const TwoTabs: Story = {
  render: () => {
    const tabs: TabItem[] = [
      { id: 'overview', label: 'Overview', icon: Home },
      { id: 'settings', label: 'Settings', icon: Settings },
    ];
    const [active, setActive] = useState('overview');
    return <TabNavigation tabs={tabs} activeTab={active} onTabChange={setActive} />;
  },
  args: { tabs: defaultTabs },
};

/**
 * Default tab set to a non-first tab.
 */
export const DefaultTabOverride: Story = {
  render: () => {
    const [active, setActive] = useState('settings');
    return <TabNavigation tabs={defaultTabs} activeTab={active} onTabChange={setActive} />;
  },
  args: { tabs: defaultTabs },
};

/**
 * Custom className on the container.
 */
export const CustomClassName: Story = {
  render: () => {
    const [active, setActive] = useState('overview');
    return (
      <TabNavigation
        tabs={defaultTabs}
        activeTab={active}
        onTabChange={setActive}
        className="rounded-t-lg bg-ods-card"
      />
    );
  },
  args: { tabs: defaultTabs },
};

/**
 * Many tabs that overflow the container — scroll to see fade shadows appear.
 */
export const ScrollShadows: Story = {
  render: () => {
    const [active, setActive] = useState('overview');
    return (
      <div style={{ maxWidth: 500 }}>
        <TabNavigation tabs={manyTabs} activeTab={active} onTabChange={setActive} />
      </div>
    );
  },
  args: { tabs: manyTabs },
};

/**
 * Custom shadow color using `shadowClassName` — red gradient edges.
 */
export const CustomShadowColor: Story = {
  render: () => {
    const [active, setActive] = useState('overview');
    return (
      <div style={{ maxWidth: 500 }}>
        <TabNavigation tabs={manyTabs} activeTab={active} onTabChange={setActive} shadowClassName="from-red-500" />
      </div>
    );
  },
  args: { tabs: manyTabs },
};

/**
 * Shadows on a custom background — shadow color matches the container.
 */
export const ShadowOnCustomBackground: Story = {
  render: () => {
    const [active, setActive] = useState('overview');
    return (
      <div style={{ maxWidth: 500 }} className="rounded-lg bg-ods-card">
        <TabNavigation
          tabs={manyTabs}
          activeTab={active}
          onTabChange={setActive}
          className="rounded-t-lg bg-ods-card"
          shadowClassName="from-ods-card"
        />
      </div>
    );
  },
  args: { tabs: manyTabs },
};

/**
 * Few tabs that fit without overflow — no shadows should appear.
 */
export const NoShadows: Story = {
  render: () => {
    const tabs: TabItem[] = [
      { id: 'overview', label: 'Overview', icon: Home },
      { id: 'settings', label: 'Settings', icon: Settings },
    ];
    const [active, setActive] = useState('overview');
    return <TabNavigation tabs={tabs} activeTab={active} onTabChange={setActive} />;
  },
  args: { tabs: defaultTabs },
};

/** A list beside its panel, for labels that are sentences: the arrows, Home and End move between the rows. */
export const Vertical: Story = {
  args: { tabs: defaultTabs },
  render: () => {
    function VerticalTabs() {
      const [active, setActive] = useState('geo');
      return (
        <div className="max-w-[340px]">
          <TabNavigation
            orientation="vertical"
            label="Top stories"
            activeTab={active}
            onTabChange={setActive}
            tabs={[
              {
                id: 'geo',
                label: 'Map-sharing software some companies run is under attack through two flaws',
                icon: Globe,
              },
              { id: 'cloud', label: 'A flaw in a cloud service let outsiders handle stored keys', icon: Cloud },
              {
                id: 'lock',
                label: 'The December update fixes more than 1,300 flaws, some already used in attacks',
                icon: Lock,
              },
            ]}
          />
        </div>
      );
    }
    return <VerticalTabs />;
  },
};
