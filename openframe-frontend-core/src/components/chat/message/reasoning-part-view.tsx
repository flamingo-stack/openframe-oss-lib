import { ThinkingDisplay } from '../thinking-display';
import type { PartViewProps } from './message-body.types';

/** How the assistant reasons is the operator's to read, never the end client's. */
export function ReasoningPartView({ part, index, view }: PartViewProps<'reasoning'>) {
  if (view.approvalVariant === 'client') return null;
  return <ThinkingDisplay text={part.text} isStreaming={view.isTyping && index === view.parts.length - 1} />;
}
