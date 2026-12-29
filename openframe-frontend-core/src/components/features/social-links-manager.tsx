'use client';

import { createElement } from 'react';
import { cn } from '../../utils/cn';
import { normalizeSocialPlatform } from '../../utils/social-platforms';
import { PlusCircleIcon, TrashIcon } from '../icons-v2-generated';
import { socialIcon } from '../social-icon-row';
import { Button, Input, Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '../ui';
import { LoadingWhen } from '../ui/loading-scope';

export interface SocialLink {
  platform: string;
  url: string;
  username?: string;
  /** `internal` links render only on company-hub (server-enforced); default `external`. */
  visibility?: 'external' | 'internal';
}

export interface SocialPlatform {
  id: string;
  name: string;
  display_name: string;
  icon_name: string;
  url_pattern?: string;
  placeholder?: string;
  enabled: boolean;
}

interface SocialLinksManagerProps {
  links: SocialLink[];
  onChange: (links: SocialLink[]) => void;
  /** The networks a link can be on, in the order offered: the host's own list. */
  platforms?: SocialPlatform[];
  /** Let the person choose who sees each link. Off where every link is public (a member's own page). */
  showVisibility?: boolean;
  /** What is wrong with a link as typed, said under its address; undefined when nothing is. */
  errorOf?: (link: SocialLink) => string | undefined;
  /** The networks are still read: every link is drawn in its own box. */
  loading?: boolean;
  className?: string;
}

const NO_PLATFORMS: SocialPlatform[] = [];

/** The network's mark, or the globe for one with no drawing. */
function networkIcon(platform: SocialPlatform) {
  // The host's icon name may be one we have no drawing for: then the network's own name decides.
  const icon = [platform.icon_name, platform.name, 'website']
    .map(name => socialIcon(normalizeSocialPlatform(name) ?? ''))
    .find(Boolean);
  return icon ? createElement(icon, { className: 'h-5 w-5 shrink-0 text-ods-text-secondary' }) : null;
}

/**
 * A person's social links: any number, each on one of the host's networks. Laid out as the product's other lists of
 * fields (`ScriptArguments`): plain rows, each with its own remove button, and the add button under them. Where a row
 * is too narrow (a phone, a form's side column) the network sits over its address.
 */
export function SocialLinksManager({
  links,
  onChange,
  platforms = NO_PLATFORMS,
  showVisibility = true,
  errorOf,
  loading = false,
  className,
}: SocialLinksManagerProps) {
  const updateLink = (index: number, part: Partial<SocialLink>) =>
    onChange(links.map((link, i) => (i === index ? { ...link, ...part } : link)));

  return (
    <LoadingWhen loading={loading}>
      <div className={cn('flex flex-col gap-[var(--spacing-system-sf)]', className)}>
        {links.map((link, index) => {
          const platform = platforms.find(p => p.name === link.platform);
          const name = platform?.display_name ?? link.platform;
          const error = errorOf?.(link);

          return (
            <div key={index} className="flex flex-wrap items-start gap-[var(--spacing-system-xsf)]">
              <div className="min-w-0 flex-[1_1_200px]">
                <Select value={link.platform} onValueChange={value => updateLink(index, { platform: value })}>
                  <SelectTrigger aria-label="Network">
                    <SelectValue />
                  </SelectTrigger>
                  <SelectContent>
                    {platforms.map(p => (
                      <SelectItem key={p.name} value={p.name}>
                        <span className="flex items-center gap-[var(--spacing-system-xsf)]">
                          {networkIcon(p)}
                          {p.display_name}
                        </span>
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              </div>

              <div
                className={cn(
                  'flex min-w-0 items-start gap-[var(--spacing-system-xsf)]',
                  showVisibility ? 'flex-[999_1_340px]' : 'flex-[999_1_260px]',
                )}
              >
                {/* The field hangs its message under itself, outside its own height: this is its room. */}
                <div className={cn('min-w-0 flex-1', error && 'mb-[var(--spacing-system-mf)]')}>
                  <Input
                    aria-label={`${name} address`}
                    placeholder={platform?.placeholder || 'Profile URL'}
                    value={link.url}
                    error={error}
                    onChange={e => updateLink(index, { url: e.target.value })}
                    onKeyDown={e => {
                      if (e.key === 'Enter') {
                        e.preventDefault();
                        e.stopPropagation();
                      }
                    }}
                  />
                </div>

                {showVisibility && (
                  <div className="w-[120px] shrink-0">
                    <Select
                      value={link.visibility ?? 'external'}
                      onValueChange={value => updateLink(index, { visibility: value as SocialLink['visibility'] })}
                    >
                      <SelectTrigger aria-label="Social link visibility">
                        <SelectValue />
                      </SelectTrigger>
                      <SelectContent>
                        <SelectItem value="external">Public</SelectItem>
                        <SelectItem value="internal">Internal</SelectItem>
                      </SelectContent>
                    </Select>
                  </div>
                )}

                <Button
                  type="button"
                  variant="outline"
                  size="icon"
                  aria-label={`Remove ${name}`}
                  onClick={() => onChange(links.filter((_, i) => i !== index))}
                  leftIcon={<TrashIcon size={24} className="text-ods-error" />}
                />
              </div>
            </div>
          );
        })}

        <Button
          variant="outline"
          size="small"
          type="button"
          onClick={() => onChange([...links, { platform: platforms[0]?.name || 'website', url: '' }])}
          className="self-start"
          leftIcon={<PlusCircleIcon className="text-ods-text-secondary" />}
        >
          Add Social Link
        </Button>
      </div>
    </LoadingWhen>
  );
}
