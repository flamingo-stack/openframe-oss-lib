import type { NavLink, NavMenu } from '../../types/navigation';

/** A named group of the mobile sheet. */
export interface MobileNavSection {
  id: string;
  title: string;
  links: NavLink[];
  /** The menu's social row goes under this group. */
  showSocial: boolean;
}

export interface MobileNavSections {
  /** The menus that are a link themselves: listed first, under no caption. */
  plain: NavLink[];
  sections: MobileNavSection[];
}

/**
 * The header's menus as the mobile sheet lists them: every link in view, in named groups. A column is a group named by
 * its own title, else by its menu's label; a menu's side links follow the same way. Two groups of one menu that end up
 * with one name are one group, a link in `skip` (one the Account group already holds) is left out, and a group left
 * with nothing is not listed.
 */
export function mobileNavSections(menus: NavMenu[], skip: ReadonlySet<string>): MobileNavSections {
  const plain: NavLink[] = [];
  const sections: MobileNavSection[] = [];
  for (const menu of menus) {
    const groups = [
      ...(menu.columns ?? []).map(group => ({ title: group.title ?? menu.label, links: group.links })),
      { title: menu.sideTitle ?? menu.label, links: menu.sideLinks ?? [] },
    ].filter(group => group.links.length > 0);

    if (groups.length === 0) {
      if (menu.href && !skip.has(menu.href)) {
        plain.push({ id: menu.id, label: menu.label, href: menu.href, iconName: menu.iconName });
      }
      continue;
    }

    const byTitle = new Map<string, NavLink[]>();
    for (const { title, links } of groups) {
      const kept = links.filter(link => !skip.has(link.href));
      if (kept.length > 0) byTitle.set(title, [...(byTitle.get(title) ?? []), ...kept]);
    }
    const named = [...byTitle].map(([title, links]) => ({ id: `${menu.id}-${links[0].id}`, title, links }));
    sections.push(
      ...named.map((section, index) => ({
        ...section,
        showSocial: !!menu.showSocial && index === named.length - 1,
      })),
    );
  }
  return { plain, sections };
}
