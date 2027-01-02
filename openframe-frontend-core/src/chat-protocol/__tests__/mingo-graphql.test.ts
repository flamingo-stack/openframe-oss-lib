/**
 * The one OpenFrame chat history document, and the read of its answer.
 */

import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { buildSchema, parse, validate } from 'graphql';
import { describe, expect, it } from 'vitest';
import {
  historicalMessageOfNode,
  MINGO_MESSAGES_QUERY,
  mingoMessagesPage,
  mingoMessagesQuery,
  mingoMessagesVariables,
} from '../mingo-graphql';

/** A federation subgraph's SDL as a plain schema: its `@link` header and empty root types dropped, the federation
 *  directives declared. */
function subgraphSchema(sdl: string) {
  const plain = sdl.replace(/^extend schema @link\(.*\)\s*$/m, '').replace(/^(type \w+)\s*\{\s*\}/gm, '$1');
  const federation = ['key(fields: String!)', 'shareable', 'override(from: String!)']
    .map(directive => `directive @${directive} repeatable on OBJECT | FIELD_DEFINITION`)
    .join('\n');
  return buildSchema(`${federation}\n${plain}`, { assumeValidSDL: true });
}

describe('the document', () => {
  it('parses, and selects the parts by their own name', () => {
    const document = parse(MINGO_MESSAGES_QUERY);
    expect(document.definitions).toHaveLength(1);
    expect(MINGO_MESSAGES_QUERY).toMatch(/\bparts \{/);
    expect(MINGO_MESSAGES_QUERY).not.toMatch(/\bmessageData\b/);
  });

  // A fragment on a type the ai-agent no longer has (`AttachmentsData`) only worked through its frozen-client converter;
  // the document has to stand on the schema itself.
  it("is valid against the ai-agent's schema", () => {
    const sdl = readFileSync(resolve(__dirname, '../__fixtures__/ai-agent-schema.graphqls'), 'utf8');
    const errors = validate(subgraphSchema(sdl), parse(MINGO_MESSAGES_QUERY));
    expect(errors.map(error => error.message)).toEqual([]);
  });

  // The email selections name types only a backend with email-to-ticket on has: never in the default document, and
  // valid once the feature's schema file is loaded on top.
  it('asks for email messages only on request, and then against the email-to-ticket schema', () => {
    expect(MINGO_MESSAGES_QUERY).not.toMatch(/EmailData|EmailOwner/);
    const email = mingoMessagesQuery({ email: true });
    expect(email).toMatch(/\.\.\. on EmailData \{/);
    expect(email).toMatch(/\.\.\. on EmailOwner \{/);
    const base = readFileSync(resolve(__dirname, '../__fixtures__/ai-agent-schema.graphqls'), 'utf8');
    const feature = readFileSync(
      resolve(__dirname, '../__fixtures__/ai-agent-email-to-ticket-schema.graphqls'),
      'utf8',
    );
    expect(validate(subgraphSchema(`${base}\n${feature}`), parse(email)).map(error => error.message)).toEqual([]);
    expect(validate(subgraphSchema(base), parse(email)).length).toBeGreaterThan(0);
  });

  it("asks whether a question takes only its options on request, and then against that backend's schema", () => {
    expect(MINGO_MESSAGES_QUERY).not.toContain('listedOnly');
    const asked = mingoMessagesQuery({ askListedOnly: true });
    const base = readFileSync(resolve(__dirname, '../__fixtures__/ai-agent-schema.graphqls'), 'utf8');
    const feature = 'extend type AskData { listedOnly: Boolean }';
    expect(validate(subgraphSchema(`${base}\n${feature}`), parse(asked)).map(error => error.message)).toEqual([]);
    expect(validate(subgraphSchema(base), parse(asked)).length).toBeGreaterThan(0);
  });

  it('asks for one page newest first', () => {
    expect(mingoMessagesVariables({ dialogId: 'd', limit: 20 })).toEqual({
      dialogId: 'd',
      chatType: null,
      cursor: null,
      limit: 20,
      sortField: 'createdAt',
      sortDirection: 'DESC',
    });
  });
});

describe('the answer', () => {
  it('puts every aliased field back under the name the decoder reads, and drops an empty one', () => {
    const message = historicalMessageOfNode({
      id: 'm',
      createdAt: '2026-11-04T10:00:00Z',
      parts: [
        { type: 'ESCALATION_OFFER', offerId: 'o', state: 'PENDING', offerText: 'Hand off?' },
        { type: 'TICKET_ESCALATED', ticketId: 't', escalatedText: 'Escalated.' },
        { type: 'TICKET_FILES_ADDED', filesTicketId: 'VGlja2V0OnQ', ticketNumber: 1003, attachedFileCount: 2 },
        { type: 'TICKET_EVENT', kind: 'REOPENED', ticketEventReason: 'Asked again' },
        { type: 'ASK', askIntro: null, question: 'Which?', options: [] },
        { type: 'TEXT', text: 'plain' },
      ],
    });
    expect(message.parts).toEqual([
      { type: 'ESCALATION_OFFER', offerId: 'o', state: 'PENDING', text: 'Hand off?' },
      { type: 'TICKET_ESCALATED', ticketId: 't', text: 'Escalated.' },
      { type: 'TICKET_FILES_ADDED', ticketId: 'VGlja2V0OnQ', ticketNumber: 1003, attachedFileCount: 2 },
      { type: 'TICKET_EVENT', kind: 'REOPENED', reason: 'Asked again' },
      { type: 'ASK', question: 'Which?', options: [] },
      { type: 'TEXT', text: 'plain' },
    ]);
  });

  it('reads a page oldest first, with the cursor of the page before it only when there is one', () => {
    const node = (id: string) => ({ id, createdAt: '2026-11-04T10:00:00Z', parts: [] });
    const pageInfo = { hasPreviousPage: false, startCursor: 'a', endCursor: 'b' };
    expect(
      mingoMessagesPage({
        edges: [
          { cursor: 'b', node: node('new') },
          { cursor: 'a', node: node('old') },
        ],
        pageInfo: { ...pageInfo, hasNextPage: true },
      }),
    ).toEqual({ messages: [node('old'), node('new')], nextCursor: 'b' });
    expect(mingoMessagesPage({ edges: [], pageInfo: { ...pageInfo, hasNextPage: false } }).nextCursor).toBeNull();
  });
});
