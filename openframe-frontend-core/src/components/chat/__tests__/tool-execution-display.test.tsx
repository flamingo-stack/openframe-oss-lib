/**
 * `ToolExecutionDisplay` — the running/ran-a-tool row.
 *
 * These pin WHO gets an expander. A remote (MCP) read-only tool publishes no
 * parameters and no result on purpose, so a chevron on that row opens an empty
 * box — the failure this file exists to prevent. Local tools, and anything that
 * actually has detail, must keep theirs.
 */

import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import { ToolExecutionDisplay } from '../tool-execution-display';
import type { ToolExecutionData } from '../types/message.types';

/**
 * The `EXECUTING_TOOL` shape the backend sends for a remote read-only tool: a
 * human title, and nothing else to show.
 *
 * `integratedToolType: ''` is what a remote tool looks like after decoding —
 * the wire sends `null` and the decoder normalizes it (`strOr`). That empty
 * value is the marker "not one of our integrations".
 */
const remoteRead: ToolExecutionData = {
  type: 'EXECUTING_TOOL',
  integratedToolType: '',
  toolFunction: 'search_records',
  toolTitle: 'Searching OpenFrame resources',
  toolExecutionRequestId: 'execution-123',
};

/** The row is a `<button>` only when it can be expanded. */
const expander = () => screen.queryByRole('button');

describe('ToolExecutionDisplay', () => {
  it('renders a remote read-only tool as a static row', () => {
    render(<ToolExecutionDisplay message={remoteRead} assistantType="mingo" />);

    expect(screen.getByText('Searching OpenFrame resources')).toBeTruthy();
    expect(expander()).toBeNull();
  });

  it("says the run's own words after the command", () => {
    const done: ToolExecutionData = {
      ...remoteRead,
      type: 'EXECUTED_TOOL',
      success: true,
      statusLabel: 'Fixed on its own',
    };
    render(<ToolExecutionDisplay message={done} assistantType="mingo" />);
    expect(screen.getByText('Searching OpenFrame resources · Fixed on its own')).toBeInTheDocument();
  });

  it.each([
    ['its explanation', { toolExplanation: 'Clears the update cache.' }, 'Clears the update cache.'],
    ['the first line of what it ran', {}, 'Stop-Service wuauserv'],
  ])('a run with no title is called by %s, never by its whole script', (_name, words, label) => {
    const { toolTitle: _title, ...untitled } = remoteRead;
    const parameters = { script: '\nStop-Service wuauserv\nRemove-Item C:\\Cache -Recurse' };
    render(<ToolExecutionDisplay message={{ ...untitled, ...words, parameters }} assistantType="mingo" />);
    expect(expander()).toHaveTextContent(label);
    expect(expander()).not.toHaveTextContent('Remove-Item');
  });

  it('keeps the expander when a remote tool does have a result', () => {
    render(
      <ToolExecutionDisplay
        message={{ ...remoteRead, type: 'EXECUTED_TOOL', success: true, result: '{"tickets":[]}' }}
        assistantType="mingo"
      />,
    );
    expect(expander()).toBeTruthy();
  });

  it('keeps the expander when a remote tool does have arguments', () => {
    render(<ToolExecutionDisplay message={{ ...remoteRead, parameters: { query: 'agent' } }} assistantType="mingo" />);
    expect(expander()).toBeTruthy();
  });

  it('opens nothing while a run has nothing to show yet, and says that it works', () => {
    render(<ToolExecutionDisplay message={{ ...remoteRead, integratedToolType: 'FLEET' }} assistantType="mingo" />);
    expect(expander()).toBeNull();
    expect(screen.getByRole('img', { name: 'Working on it' })).toBeTruthy();
  });

  it('drops the expander once a local run ends with no arguments and no result', () => {
    // Its "Result:" placeholder is gone with the run, so nothing is left behind the chevron.
    render(
      <ToolExecutionDisplay
        message={{ ...remoteRead, integratedToolType: 'FLEET', type: 'EXECUTED_TOOL', success: true }}
        assistantType="mingo"
      />,
    );
    expect(screen.getByText('Searching OpenFrame resources')).toBeTruthy();
    expect(expander()).toBeNull();
  });

  it('names what ran when the backend sent no title, never a blank line', () => {
    const untitled = { ...remoteRead, toolTitle: undefined };
    const { rerender } = render(<ToolExecutionDisplay message={untitled} assistantType="mingo" />);
    expect(screen.getByText('search_records')).toBeTruthy();
    rerender(
      <ToolExecutionDisplay message={{ ...untitled, parameters: { command: 'Get-Service' } }} assistantType="mingo" />,
    );
    expect(expander()).toHaveTextContent('Get-Service');
  });

  it('never tells the end client the command, even when no words came for the run', () => {
    render(
      <ToolExecutionDisplay
        message={{ ...remoteRead, toolTitle: undefined, parameters: { command: 'Remove-Item C:/Temp' } }}
        assistantType="fae"
        variant="client"
      />,
    );
    expect(screen.getByText('Working on your request')).toBeTruthy();
    expect(screen.queryByText(/Remove-Item/)).toBeNull();
    expect(expander()).toBeNull();
  });

  it('is a line of text, not a box, and says a failure without being opened', () => {
    render(
      <ToolExecutionDisplay
        message={{ ...remoteRead, type: 'EXECUTED_TOOL', success: false, result: 'No answer from the device' }}
        assistantType="mingo"
      />,
    );
    expect(expander()).toHaveAttribute('data-tone', 'inline');
    expect(screen.getByRole('img', { name: 'Failed' })).toBeTruthy();
    expect(expander()).toHaveAttribute('aria-expanded', 'false');
  });

  it('says how long a run took', () => {
    render(
      <ToolExecutionDisplay
        message={{
          ...remoteRead,
          type: 'EXECUTED_TOOL',
          success: true,
          startedAt: '2026-12-26T10:00:00.000Z',
          endedAt: '2026-12-26T10:01:12.400Z',
        }}
        assistantType="mingo"
      />,
    );
    expect(screen.getByText('1m 12s')).toBeTruthy();
  });
});
