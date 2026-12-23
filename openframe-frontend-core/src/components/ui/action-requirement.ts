/**
 * What an action needs that the person using it may not have: a permission, a plan, a state of the record. The host
 * decides whether it is met; the lib only draws the answer. Unmet, the action stays where it is, drawn disabled, and
 * says why: a button in its tooltip, a menu row in its secondary line (a disabled row takes no pointer, so a tooltip
 * on it would never open, and a phone has no hover either).
 *
 * Met, the action is drawn exactly as without it, so a host can pass a requirement on every action and let the answer
 * decide.
 */
export interface ActionRequirement {
  /** The person may run the action. */
  met: boolean;
  /** Why they may not, in a few words the person can act on ("Needs Manage on Devices"). Shown only when unmet. */
  reason: string;
}

/** An action shape the requirement applies to: anything with `disabled`, and a `requires` of its own. */
interface RequirableItem {
  disabled?: boolean;
  description?: string;
  requires?: ActionRequirement;
  submenu?: RequirableItem[];
  /** The row's second target (open in a new tab, the Mingo half of a split button). */
  iconAction?: { disabled?: boolean };
}

/** The first unmet requirement of the ones given, nearest first; `undefined` when every one is met or none is given. */
export function unmetRequirement(...requirements: Array<ActionRequirement | undefined>): ActionRequirement | undefined {
  return requirements.find(requirement => requirement != null && !requirement.met);
}

/**
 * A menu row with its requirement applied: unmet, it is disabled and its secondary line is the reason (in place of a
 * description of its own: why the row cannot be used is what the person needs to read there). A submenu's rows and the
 * row's second target (`iconAction`) take the row's requirement too: an action someone may not run has no part they
 * may. `inherited` is a group's requirement.
 */
export function applyItemRequirement<T extends RequirableItem>(item: T, inherited?: ActionRequirement): T {
  const unmet = unmetRequirement(item.requires, inherited);
  const submenu = item.submenu?.map(child => applyItemRequirement(child, unmet));
  const submenuChanged = submenu?.some((child, index) => child !== item.submenu?.[index]) ?? false;
  if (unmet)
    return {
      ...item,
      disabled: true,
      description: unmet.reason,
      ...(submenu ? { submenu } : {}),
      ...(item.iconAction ? { iconAction: { ...item.iconAction, disabled: true } } : {}),
    };
  // Nothing to apply: the row itself, so a menu with every requirement met is the very groups it was given.
  return submenuChanged ? { ...item, submenu } : item;
}
