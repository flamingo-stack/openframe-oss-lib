import { render, screen } from '@testing-library/react';
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import { LIVE_SOURCE_LOGOS } from '../../../types/data-sync';
import { DataAttribution } from '../data-attribution';

const pictured = ['CISA', 'The Record', 'Rapid7'].map(name => ({
  key: name,
  name,
  avatarUrl: `https://example.com/${name}.png`,
}));
const channels = [
  { label: 'MCP', href: '/developers#mcp' },
  { label: 'API', href: '/developers#api' },
  { label: 'RSS', href: '/developers#rss' },
];

describe('DataAttribution, live', () => {
  it('counts the sources, pictures them and names every way to get the data', () => {
    const { container } = render(
      <DataAttribution live={{ total: 57, pictured }} sourcesHref="/leaderboard" channels={channels} />,
    );
    expect(container).toHaveTextContent('Live from 57 sources');
    expect(container).toHaveTextContent('Also available over MCP, API and RSS');
    expect(screen.getByRole('link', { name: '57 sources' })).toHaveAttribute('href', '/leaderboard');
    expect(screen.getByRole('link', { name: 'RSS' })).toHaveAttribute('href', '/developers#rss');
    expect(screen.getByRole('group', { name: 'Sources: CISA, The Record, Rapid7' })).toBeInTheDocument();
  });

  it('says only what a platform serves', () => {
    const { container, rerender } = render(
      <DataAttribution live={{ total: 3, pictured }} sourcesHref="/leaderboard" channels={channels.slice(2)} />,
    );
    expect(container).toHaveTextContent('Also available over RSS');
    rerender(<DataAttribution live={{ total: 3, pictured }} sourcesHref="/leaderboard" />);
    expect(container).not.toHaveTextContent('Also available');
  });

  it('holds as many logos while it loads as it draws', () => {
    const html = renderToStaticMarkup(<DataAttribution loading live={null} sourcesHref="/leaderboard" />);
    expect(html.match(/data-loading-item/g)).toHaveLength(LIVE_SOURCE_LOGOS);
  });

  it('keeps its words while the sources are read, and draws nothing when they could not be', () => {
    const { container, rerender } = render(
      <DataAttribution loading live={null} sourcesHref="/leaderboard" channels={channels} />,
    );
    expect(container).toHaveTextContent(/^Live from\s*Also available over MCP, API and RSS$/);
    rerender(<DataAttribution live={null} sourcesHref="/leaderboard" channels={channels} />);
    expect(container).toBeEmptyDOMElement();
  });
});
