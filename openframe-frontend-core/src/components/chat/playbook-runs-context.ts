import { createContext, useContext } from 'react';

import type { PlaybookRuns } from './hooks/use-thread-playbooks';
import type { PlaybookRunLiveness } from './types/message.types';

/** How each run of the thread stands, by its plan's id: a plan outside a thread stands as its steps say. */
const PlaybookRunsContext = createContext<PlaybookRuns>({});

export const PlaybookRunsProvider = PlaybookRunsContext.Provider;

/** Whether the thread's playbook takes only the answers its questions list (`ThreadPlaybooks.listedOnly`). */
const PlaybookListedOnlyContext = createContext(false);

export const PlaybookListedOnlyProvider = PlaybookListedOnlyContext.Provider;

export const usePlaybookTakesListedOnly = (): boolean => useContext(PlaybookListedOnlyContext);

export const usePlaybookLiveness = (planId: string): PlaybookRunLiveness | undefined =>
  useContext(PlaybookRunsContext)[planId];
