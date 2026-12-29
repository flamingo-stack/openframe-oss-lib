import { render, screen } from '@testing-library/react';
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import { SOURCES_ROW_FACES } from '../../../types/data-sync';
import { LiveDataAttribution } from '../live-data-attribution';

const sources = ['CISA', 'The Record', 'Rapid7'].map(name => ({
  key: name,
  name,
  avatarUrl: `https://example.com/${name}.png`,
}));
const channels = [
  { label: 'MCP', href: '/developers#mcp' },
  { label: 'API', href: '/developers#api' },
  { label: 'RSS', href: '/developers#rss' },
];

describe('LiveDataAttribution', () => {
  it('counts the sources, pictures them and names every way to get the data', () => {
    const { container } = render(
      <LiveDataAttribution live={{ total: 57, sources }} sourcesHref="/leaderboard" channels={channels} />,
    );
    expect(container).toHaveTextContent('CISA, The Record and 55 more');
    expect(container).toHaveTextContent('Also available over MCP, API and RSS');
    expect(screen.getByRole('link', { name: /55 more/ })).toHaveAttribute('href', '/leaderboard');
    expect(screen.getByRole('link', { name: 'RSS' })).toHaveAttribute('href', '/developers#rss');
    expect(screen.getByRole('group', { name: 'Sources: CISA, The Record, Rapid7 and 54 more' })).toBeInTheDocument();
  });

  it('says only what a platform serves', () => {
    const { container, rerender } = render(
      <LiveDataAttribution live={{ total: 3, sources }} sourcesHref="/leaderboard" channels={channels.slice(2)} />,
    );
    expect(container).toHaveTextContent('Also available over RSS');
    rerender(<LiveDataAttribution live={{ total: 3, sources }} sourcesHref="/leaderboard" />);
    expect(container).not.toHaveTextContent('Also available');
  });

  it('holds as many faces while it loads as it draws', () => {
    const html = renderToStaticMarkup(<LiveDataAttribution loading live={null} sourcesHref="/leaderboard" />);
    expect(html.match(/data-loading-item/g)).toHaveLength(SOURCES_ROW_FACES);
  });

  it('keeps its words while the sources are read, and draws nothing when they could not be', () => {
    const { container, rerender } = render(
      <LiveDataAttribution loading live={null} sourcesHref="/leaderboard" channels={channels} />,
    );
    expect(container).toHaveTextContent(/^Live from\s*Also available over MCP, API and RSS$/);
    rerender(<LiveDataAttribution live={null} sourcesHref="/leaderboard" channels={channels} />);
    expect(container).toBeEmptyDOMElement();
  });
});
