/** THE words for someone in a demo: what they do and where, wherever a demo names them. Pure, server-safe. */
import type { DemoConversationPerson } from '../types/demo-conversation';

/** Words inside a sentence: "office manager", "IT lead" (letters that stand for words keep their case). */
const inSentence = (words: string): string =>
  /^[A-Z][a-z]/.test(words) ? words.charAt(0).toLowerCase() + words.slice(1) : words;

/** The line under their name: "Office manager, winery". Undefined when nothing is said of them. */
export function demoPersonAbout({ role, business }: Omit<DemoConversationPerson, 'name'>): string | undefined {
  if (!role) return business ?? undefined;
  return business ? `${role}, ${inSentence(business)}` : role;
}

/** In a sentence: "Nora Quill, office manager". */
export const demoPersonInSentence = ({ name, role }: DemoConversationPerson): string =>
  role ? `${name}, ${inSentence(role)}` : name;
