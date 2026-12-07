/**
 * The attribute every host sets on `<html>` for its resolved theme: `ThemeProvider` (next-themes) and a host that sets
 * it itself (the desktop chat). A module of its own, with no imports, so a reader of the theme (`useDocumentTheme`)
 * does not pull next-themes into a chat bundle. Exported to apps beside `ThemeProvider` (`components/features`).
 */
export const THEME_ATTRIBUTE = 'data-theme';
