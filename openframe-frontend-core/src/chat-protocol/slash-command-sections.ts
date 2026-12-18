/**
 * The `/` menu's arrangement. The sections are the server's: each command names the section it is listed under (its key
 * and heading), and the commands come in the server's section order, so the menu draws a heading where the section
 * changes and leaves out a section with no command.
 */

/** The section a command is listed under: its key, and the heading drawn over it. */
export interface SlashCommandSection {
  key: string;
  label: string;
}

/** The heading of the row a typed name matches best, drawn above every section. */
export const SLASH_COMMAND_BEST_MATCH_LABEL = 'Best match';

/** One row of the menu as drawn: the command, and the heading drawn above it when one starts there. */
export interface ArrangedSlashCommand<T> {
  command: T;
  heading: string | null;
  /** The row whose heading it is listed under (the best match is alone under its own); null for a row of no section. */
  under: number | null;
}

/**
 * The menu as drawn: the command whose name is typed (whole, else the first whose name starts with it, in the server's
 * order) under "Best match", then the rest as the server ordered them, a heading where a section starts. Sections alone
 * would bury `/faqs` when `faqs` is typed; the best match is what Enter takes.
 */
export function arrangeSlashCommands<T extends { id: string; section?: SlashCommandSection }>(
  commands: readonly T[],
  typed: string,
): ArrangedSlashCommand<T>[] {
  const query = typed.trim().toLowerCase();
  const best = query
    ? (commands.find(c => c.id.toLowerCase() === query) ?? commands.find(c => c.id.toLowerCase().startsWith(query)))
    : undefined;
  const rest = commands.filter(c => c !== best);
  const rows: ArrangedSlashCommand<T>[] = best
    ? [{ command: best, heading: SLASH_COMMAND_BEST_MATCH_LABEL, under: 0 }]
    : [];
  let under: number | null = null;
  rest.forEach((command, at) => {
    const section = command.section;
    const opens = section && section.key !== rest[at - 1]?.section?.key;
    if (opens) under = rows.length;
    else if (!section) under = null;
    rows.push({ command, heading: opens ? section.label : null, under });
  });
  return rows;
}
