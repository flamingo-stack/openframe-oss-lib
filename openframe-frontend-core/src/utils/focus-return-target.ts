/**
 * Where a closing dialog returns the focus: to its opener, or, when a menu's row opened it, to the menu's button, since
 * the row is gone with its menu by then. A Radix menu is labelled by its button, and a submenu by the row that opens it,
 * so a submenu leads up to the root menu's button. A menu labelled by anything else (a heading) has no button to go to.
 */
export const focusReturnTarget = (opener: HTMLElement | null): HTMLElement | null => {
  const menu = opener?.closest('[role="menu"][aria-labelledby]');
  const button = document.getElementById(menu?.getAttribute('aria-labelledby') ?? '');
  if (!menu || !button || menu.contains(button) || button.getAttribute('aria-haspopup') !== 'menu') return opener;
  return focusReturnTarget(button);
};
