/**
 * The sections of the `/` menu, in the order the menu shows them: what acts on your own things first, then what looks
 * one of them up, then what reads the knowledge base, then what is about the chat itself. The server names each command's section; the menu draws a
 * heading where the section changes and leaves out a section with no command.
 */
export const SLASH_COMMAND_SECTIONS = ['playbooks', 'actions', 'lookups', 'knowledge', 'general'] as const;

export type SlashCommandSection = (typeof SLASH_COMMAND_SECTIONS)[number];

/** Each section's heading. */
export const SLASH_COMMAND_SECTION_LABELS: Record<SlashCommandSection, string> = {
  playbooks: 'Playbooks',
  actions: 'Actions',
  lookups: 'Look up',
  knowledge: 'Knowledge base',
  general: 'General',
};

/**
 * Commands put in section order, each section keeping the order they came in (the server's ranking). A command with no
 * section goes last.
 */
export function inSectionOrder<T extends { section?: SlashCommandSection }>(commands: readonly T[]): T[] {
  const rank = (c: T) => (c.section ? SLASH_COMMAND_SECTIONS.indexOf(c.section) : SLASH_COMMAND_SECTIONS.length);
  return commands
    .map((command, at) => ({ command, at }))
    .sort((a, b) => rank(a.command) - rank(b.command) || a.at - b.at)
    .map(({ command }) => command);
}

/** The heading of the row a typed name matches best, drawn above every section. */
export const SLASH_COMMAND_BEST_MATCH_LABEL = 'Best match';

/** One row of the menu as drawn: the command, and the heading drawn above it when one starts there. */
export interface ArrangedSlashCommand<T> {
  command: T;
  heading: string | null;
}

/**
 * The menu as drawn: the command whose name is typed (whole, else the first whose name starts with it, in the server's
 * ranking) under "Best match", then the rest in section order, a heading where a section starts. Sections alone would
 * bury `/faqs` under Actions when `faqs` is typed; the best match is what Enter takes.
 */
export function arrangeSlashCommands<T extends { id: string; section?: SlashCommandSection }>(
  commands: readonly T[],
  typed: string,
): ArrangedSlashCommand<T>[] {
  const query = typed.trim().toLowerCase();
  const best = query
    ? (commands.find(c => c.id.toLowerCase() === query) ?? commands.find(c => c.id.toLowerCase().startsWith(query)))
    : undefined;
  const rest = inSectionOrder(commands.filter(c => c !== best));
  const rows: ArrangedSlashCommand<T>[] = best ? [{ command: best, heading: SLASH_COMMAND_BEST_MATCH_LABEL }] : [];
  rest.forEach((command, at) => {
    const opens = command.section && command.section !== rest[at - 1]?.section;
    rows.push({ command, heading: opens && command.section ? SLASH_COMMAND_SECTION_LABELS[command.section] : null });
  });
  return rows;
}
