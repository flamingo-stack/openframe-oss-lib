import { AskDisplay } from '../ask-display';
import type { PartViewProps } from './message-body.types';

/** Questions asked in a row are one card. Only a run's head draws: the tail parts are pages of the card already drawn. */
export function AskPartView({ index, view }: PartViewProps<'data-ask'>) {
  const run = view.askRuns.get(index);
  return run ? <AskDisplay cards={run} onSelect={view.actions?.selectAsk} /> : null;
}
