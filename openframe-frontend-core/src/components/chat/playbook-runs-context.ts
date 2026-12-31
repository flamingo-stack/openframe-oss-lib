import { createContext, useContext } from 'react';

import type { PlaybookRuns } from './hooks/use-thread-playbooks';
import type { PlaybookRunLiveness } from './types/message.types';

/** How each run of the thread stands, by its plan's id: a plan outside a thread stands as its steps say. */
const PlaybookRunsContext = createContext<PlaybookRuns>({});

export const PlaybookRunsProvider = PlaybookRunsContext.Provider;

export const usePlaybookLiveness = (planId: string): PlaybookRunLiveness | undefined =>
  useContext(PlaybookRunsContext)[planId];
