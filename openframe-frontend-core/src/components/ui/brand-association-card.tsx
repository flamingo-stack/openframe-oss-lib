'use client';

import { ExternalLink } from 'lucide-react';
import React from 'react';
import { cn } from '../../utils/cn';
import { useNavLinkViaRuntime } from '../chat/nav-link-anchor-via-runtime';
import { Button } from './button';

export interface BrandAssociationItem {
  icon: React.ComponentType<{ size?: number; color?: string; className?: string }> | React.ReactElement;
  title: string;
  description: string;
  buttonText: string;
  link: string;
  /**
   * The platform `link` leads to, by name, when it is another of the host's
   * own platforms. The button then opens it through the shared navigation rule
   * (the one chat cards use); the host must mount the chat runtime. Omitted, it
   * is a plain outside link in a new tab.
   */
  targetPlatform?: string | null;
}

export interface BrandAssociationCardProps {
  item: BrandAssociationItem;
  className?: string;
}

/** The button to a NAMED platform: the shared navigation rule decides how it opens. */
function PlatformBrowseButton({ item }: { item: BrandAssociationItem }) {
  const linkProps = useNavLinkViaRuntime({ href: item.link, targetPlatform: item.targetPlatform });
  return (
    <Button variant="outline" linkProps={linkProps} rightIcon={<ExternalLink className="h-4 w-4" />}>
      Browse {item.buttonText}
    </Button>
  );
}

/**
 * One card. Its height never follows its copy: the title takes two lines at most, the description always takes five (a
 * longer one is cut), and the card lays its four parts (icon, title, description, button) on the grid's own rows, so in
 * a row of cards each part starts level with its neighbours', a one-line title in the middle of a two-line row.
 */
export function BrandAssociationCard({ item, className = '' }: BrandAssociationCardProps) {
  // Helper function to render icon - handle both React elements and components
  const renderIcon = () => {
    // If it's already a React element, just return it
    if (React.isValidElement(item.icon)) {
      return item.icon;
    }

    // If it's a component type, render it with props
    const IconComponent = item.icon as React.ComponentType<{ size?: number; color?: string; className?: string }>;
    return <IconComponent size={120} color="currentColor" className="h-20 w-20" />;
  };

  return (
    <div className={cn('relative row-span-4 grid grid-rows-subgrid gap-6 bg-ods-bg p-10', className)}>
      {/* Icon */}
      <div className="flex h-20 w-20 items-center justify-center">{renderIcon()}</div>

      {/* Title */}
      <h3 className="line-clamp-2 self-center text-ods-text-primary text-h2">{item.title}</h3>

      {/* Description */}
      <p className="line-clamp-5 h-[5lh] text-ods-text-secondary text-h6">{item.description}</p>

      {/* Browse Button */}
      <div>
        {item.targetPlatform ? (
          <PlatformBrowseButton item={item} />
        ) : (
          <Button variant="outline" href={item.link} openInNewTab rightIcon={<ExternalLink className="h-4 w-4" />}>
            Browse {item.buttonText}
          </Button>
        )}
      </div>
    </div>
  );
}
