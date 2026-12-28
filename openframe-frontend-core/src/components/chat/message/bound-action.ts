/** A card's Approve or Reject: its button calls with the card's own id. */
export function boundTo(handler: ((id: string) => unknown) | undefined, fallbackId: string) {
  return handler
    ? (requestId?: string) => handler(requestId ?? fallbackId) as void | boolean | Promise<void | boolean>
    : undefined;
}
