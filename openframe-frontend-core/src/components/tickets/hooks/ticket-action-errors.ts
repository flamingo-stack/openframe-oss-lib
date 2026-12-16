/**
 * How a failed ticket action becomes what a person reads: the error a failed
 * request throws (`TicketActionFailure`), how an answer or a rejected request
 * turns into one, and the copy per code (`mapTicketActionError`). Pure — no
 * React — so `use-ticket-actions.ts` keeps only the hook.
 */

import type { MappedTicketActionError, TicketActionErrorCode } from '../types';

/** Wire shape returned by the new `/api/chat/agent/ticket-action` endpoint.
 *  Flat — no decision-frame wrapping — because there's no LLM approval
 *  loop on the form path. Mirrors `ExecuteResult` from
 *  `chat-source-strategy.ts` plus `{ ok, ticket_id }` at the top so
 *  callers don't need to know about the underlying `id` field. */
export interface TicketActionResponse {
  ok?: boolean;
  ticket_id?: string;
  status?: string | null;
  mirror_synced?: boolean;
  raw?: unknown;
  error?: string;
  code?: string;
}

/** Exported so unit tests can construct an instance to exercise the
 *  per-code branches of `mapTicketActionError`. Not part of the public
 *  surface — kept out of `tickets/index.ts`. */
export class TicketActionFailure extends Error {
  code: TicketActionErrorCode;
  response?: Response;
  constructor(code: TicketActionErrorCode, message: string, response?: Response) {
    super(message);
    this.code = code;
    this.response = response;
  }
}

/** The answer's body as an object. The backend answers JSON for success and
 *  failure alike; anything that is not a JSON object (an HTML error page, an
 *  empty body, `null`) reads as `{}`. */
export async function readTicketActionBody(res: Response): Promise<TicketActionResponse> {
  const parsed: unknown = await res.json().catch(() => null);
  return parsed !== null && typeof parsed === 'object' ? parsed : {};
}

/** The failure an error answer throws. The backend's own errors carry a
 *  `code`, and their `error` text is written for the user. An answer without
 *  a code comes from in front of it (load balancer, WAF, gateway: an HTML
 *  page, an empty body, or JSON such as `{ error: "Service Unavailable" }`),
 *  so its text is no message for the user: it gets `unconfirmedMessage`, never
 *  the tool name or the status. */
export function failureFromAnswer(
  res: Response,
  body: TicketActionResponse,
  unconfirmedMessage: string,
): TicketActionFailure {
  const code = resolveErrorCode(body.code, res.status);
  const message = body.code && typeof body.error === 'string' && body.error ? body.error : unconfirmedMessage;
  return new TicketActionFailure(code, message, res);
}

/** What a rejected request throws. A request that gets no answer rejects with
 *  a TypeError ("Failed to fetch", Safari's "Load failed"); in the
 *  desktop/mobile shells the route is cross-origin, so a WAF or load-balancer
 *  refusal (no CORS headers) arrives this way and gets `unconfirmedMessage`.
 *  Errors a host throws on purpose (session gone, update required) are not
 *  TypeErrors and are returned as they are. */
export function failureFromThrown(err: unknown, unconfirmedMessage: string): unknown {
  return err instanceof TypeError ? new TicketActionFailure('UNKNOWN', unconfirmedMessage) : err;
}

/**
 * Translate a server error envelope into user-facing copy. Exported so
 * a future chat refactor can adopt the same translation table.
 */
export function mapTicketActionError(err: unknown): MappedTicketActionError {
  if (err instanceof TicketActionFailure) {
    switch (err.code) {
      case 'PROPOSAL_NOT_CLAIMABLE':
        return {
          code: err.code,
          message: 'This action was already processed.',
          supportSystemDown: false,
          removeRowFromCache: false,
        };
      case 'TICKET_NOT_FOUND':
        return {
          code: err.code,
          message: 'This ticket is no longer available.',
          supportSystemDown: false,
          removeRowFromCache: true,
        };
      case 'TICKET_OWNERSHIP_DENIED':
        return {
          code: err.code,
          message: 'You can only act on tickets you opened.',
          supportSystemDown: false,
          removeRowFromCache: false,
        };
      case 'HUBSPOT_DISCONNECTED':
        return {
          code: err.code,
          message: 'Support system temporarily unavailable.',
          supportSystemDown: true,
          removeRowFromCache: false,
        };
      case 'RATE_LIMITED': {
        const retryAfterRaw = err.response?.headers.get('Retry-After');
        const retryAfterSeconds = retryAfterRaw ? parseInt(retryAfterRaw, 10) : undefined;
        return {
          code: err.code,
          message: retryAfterSeconds
            ? `Too many actions. Try again in ${retryAfterSeconds}s.`
            : 'Too many actions. Try again shortly.',
          supportSystemDown: false,
          removeRowFromCache: false,
          ...(retryAfterSeconds ? { retryAfterSeconds } : {}),
        };
      }
      case 'INVALID_TOOL_ARGS':
        return {
          code: err.code,
          message: 'Your input was rejected. Please review and try again.',
          supportSystemDown: false,
          removeRowFromCache: false,
        };
      case 'HUBSPOT_5XX':
        return {
          code: err.code,
          message: "We couldn't reach the support system. Your reply wasn't sent — please retry in a moment.",
          supportSystemDown: false,
          removeRowFromCache: false,
        };
      case 'HUBSPOT_400_VALIDATION':
        return {
          code: err.code,
          message: 'Your reply was rejected. Please rephrase or remove unsupported content and try again.',
          supportSystemDown: false,
          removeRowFromCache: false,
        };
      case 'HUBSPOT_404_THREAD':
        return {
          code: err.code,
          message: 'This conversation is no longer accepting replies. Open a new ticket to continue.',
          supportSystemDown: false,
          removeRowFromCache: false,
        };
      case 'HUBSPOT_REPLY_UNKNOWN':
        return {
          code: err.code,
          message: "Your reply didn't go through. Please retry.",
          supportSystemDown: false,
          removeRowFromCache: false,
        };
      case 'HUBSPOT_UPDATE_AFTER_REPLY_FAILED':
        // Support's own text says the message went out and not to ask again;
        // the fallback says the same. Kept as its own case so the code
        // survives (the default branch reports UNKNOWN).
        return {
          code: err.code,
          message:
            err.message ||
            'Your message was sent, but the rest of this update may not have gone through. Check the ticket before asking again.',
          supportSystemDown: false,
          removeRowFromCache: false,
        };
      default:
        return {
          code: 'UNKNOWN',
          message: err.message || 'Something went wrong. Please try again.',
          supportSystemDown: false,
          removeRowFromCache: false,
        };
    }
  }
  return {
    code: 'UNKNOWN',
    message: err instanceof Error ? err.message : 'Something went wrong. Please try again.',
    supportSystemDown: false,
    removeRowFromCache: false,
  };
}

/** Codes that say the message part of an update failed. A failed reply
 *  shows them in the inline banner above the drawer composer, with the lib's
 *  mapped copy (other codes, such as system-down, ticket-gone or rate-limit,
 *  are row- or system-wide and covered by the toast and supportSystemDown).
 *  A failed close with a resolution note shows support's own text for them:
 *  only support knows whether the note landed (it says "may or may not have
 *  reached the ticket" when it can't tell), so a retry with the kept note
 *  could post it twice. */
export const MESSAGE_FAILURE_CODES: ReadonlySet<TicketActionErrorCode> = new Set<TicketActionErrorCode>([
  'HUBSPOT_5XX',
  'HUBSPOT_400_VALIDATION',
  'HUBSPOT_404_THREAD',
  'HUBSPOT_REPLY_UNKNOWN',
]);

/** The toast description for a failed close that carried a resolution note:
 *  support's own text for the note-failure codes, the mapped copy otherwise
 *  (CU-17tkuw6edpq). A coded answer without usable text already carries the
 *  unconfirmed copy as its message (`failureFromAnswer`). */
export function closeWithNoteFailureMessage(err: unknown, mapped: MappedTicketActionError): string {
  if (err instanceof TicketActionFailure && MESSAGE_FAILURE_CODES.has(err.code) && err.message) return err.message;
  return mapped.message;
}

/** Resolve the canonical error code from the server's body + HTTP status.
 *  Body code wins when present; status-derived code is the fallback so a
 *  bare 429/412 (no body code) still maps cleanly through the user-facing
 *  branches. */
function resolveErrorCode(bodyCode: string | undefined, status: number): TicketActionErrorCode {
  if (bodyCode) return bodyCode as TicketActionErrorCode;
  if (status === 429) return 'RATE_LIMITED';
  if (status === 412) return 'HUBSPOT_DISCONNECTED';
  return 'UNKNOWN';
}
