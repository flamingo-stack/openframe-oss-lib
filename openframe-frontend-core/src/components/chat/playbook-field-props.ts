import type { ChatPlaybookField, ChatPlaybookOption } from '../../chat-protocol/playbook';

/** What every control of a playbook's form takes: the question, its answer so far, and where a change goes. */
export interface PlaybookFieldProps {
  /** The playbook's command without its slash (`devices disk-scan`), for the records a record question lists. */
  command: string;
  field: ChatPlaybookField;
  value: readonly ChatPlaybookOption[];
  disabled: boolean;
  onChange: (next: readonly ChatPlaybookOption[]) => void;
}

/** The question as its control's label: an optional one says so. */
export const playbookQuestionOf = (field: ChatPlaybookField): string =>
  field.required ? field.question : `${field.question} (optional)`;
