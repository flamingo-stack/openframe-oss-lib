import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import type { ReactNode } from 'react';
import { renderToString } from 'react-dom/server';
import { describe, expect, it, vi } from 'vitest';
import { DevSectionView } from '../../shared/dev-section';
import { HelpCenterList } from '../help-center-list';

// The first paint: who is signed in is not read yet.
vi.mock('../../chat/hooks/use-chat-identity', () => ({
  useChatIdentity: () => ({ authTier: 'anon', isLoading: true, user: null }),
}));
// The form above the list needs the host's runtimes, and is not what is looked at here.
vi.mock('../help-center-create-form', () => ({ HelpCenterCreateForm: () => <p>the form</p> }));

const serverHtml = (node: ReactNode) =>
  renderToString(<QueryClientProvider client={new QueryClient()}>{node}</QueryClientProvider>);

describe('the sync line in the first paint of a help center section', () => {
  it('the tickets page draws none: its list states no sync, so the line would only vanish and move the page', () => {
    const page = serverHtml(<HelpCenterList title="Support Tickets" shell={false} />);
    expect(page).toContain('the form');
    expect(page).not.toContain('Data from');
  });

  it('a section whose list states its sync holds the line', () => {
    expect(serverHtml(<DevSectionView sectionKey="roadmap">{null}</DevSectionView>)).toContain('Data from');
  });
});
