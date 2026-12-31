import { AskDisplay } from '../ask-display';
import { usePlaybookTakesListedOnly } from '../playbook-runs-context';
import type { PartViewProps } from './message-body.types';

/** Questions asked in a row are one card. Only a run's head draws: the tail parts are pages of the card already drawn. */
export function AskPartView({ index, view }: PartViewProps<'data-ask'>) {
  const run = view.askRuns.get(index);
  const listedOnly = usePlaybookTakesListedOnly();
  return run ? <AskDisplay cards={run} onSelect={view.actions?.selectAsk} listedOnly={listedOnly} /> : null;
}
