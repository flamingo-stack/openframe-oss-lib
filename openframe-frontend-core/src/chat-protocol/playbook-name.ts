/** What a playbook's name may be: its `/name` and its MCP prompt name. A leaf, so an open link reads it too. */

/** The longest a playbook's name may be. */
export const PLAYBOOK_NAME_MAX = 64;

/** A playbook's name, as a pattern. */
export const PLAYBOOK_NAME_PATTERN = `[a-z][a-z0-9-]{0,${PLAYBOOK_NAME_MAX - 1}}`;
