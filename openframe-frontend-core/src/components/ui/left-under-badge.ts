/**
 * The `left` of the hidden-tags popup inside its field: under the `+N` badge, or as far left of it as it takes to end
 * inside the field. The badge sits near the field's right edge, and on a phone a popup that starts there would leave the
 * screen with its remove buttons.
 */
export function leftUnderBadge(popup: HTMLElement, badge: HTMLElement, field: HTMLElement): string {
  const underBadge = badge.getBoundingClientRect().left - field.getBoundingClientRect().left;
  const furthest = field.clientWidth - popup.offsetWidth;
  return `${Math.max(0, Math.min(underBadge, furthest))}px`;
}
