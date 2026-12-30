'use client';

import { useMemo, useSyncExternalStore } from 'react';
import { useChatRuntime } from '../../../contexts/chat-runtime-context';
import { type AppOrigins, readAppOrigins, SERVER_APP_ORIGINS, subscribeAppOrigins } from '../../../utils/app-origins';

/**
 * Where untrusted content may load media from, for the host around it: the app's origins (the server's answer while
 * hydrating, the page's own and the host's sanctioned ones after that, and again whenever a host registers its auth
 * adapter later), and the host's own public storage, which its chat runtime names.
 */
export function useMediaOrigins(): AppOrigins {
  const appOrigins = useSyncExternalStore(subscribeAppOrigins, readAppOrigins, () => SERVER_APP_ORIGINS);
  const storageOrigin = useChatRuntime()?.endpoints.supabaseStorageOrigin;
  return useMemo(() => (storageOrigin ? { ...appOrigins, storageOrigin } : appOrigins), [appOrigins, storageOrigin]);
}
