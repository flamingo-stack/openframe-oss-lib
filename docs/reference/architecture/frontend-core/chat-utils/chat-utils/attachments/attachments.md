# Attachments

The Attachments sub-module models the complete OpenFrame composer file lifecycle: validation, bounded upload, server processing, limit refill, count reconciliation, and accessible presentation.

```mermaid
stateDiagram-v2
    [*] --> uploading: accepted
    [*] --> error: rejected
    uploading --> scanning: server scans
    uploading --> ready: server ready
    uploading --> error: failed
    scanning --> ready: passed
    scanning --> error: blocked
    error --> uploading: limit refilled
    ready --> [*]: sent
```

## Responsibilities

- Validate magic bytes, text probes, size, archive policy, and message/chat limits.
- Queue uploads with bounded concurrency and abort-aware callbacks.
- Apply immutable tray transitions for progress, scanning, ready, blocked, and failed states.
- Refill locally limit-refused files in tray order when capacity changes.
- Track server counts plus locally in-flight attachments so eventual consistency does not undercount.
- Produce captions, error notes, counters, token summaries, accessible names, and the Send gate.

Client validation improves feedback but is not a security boundary; the server validates again. Progress stops at 99% until completion, and local image previews take precedence over server thumbnails.

## Related Generated Reference

See [Attachments Reference](../../attachments.md).
