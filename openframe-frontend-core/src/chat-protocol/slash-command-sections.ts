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
