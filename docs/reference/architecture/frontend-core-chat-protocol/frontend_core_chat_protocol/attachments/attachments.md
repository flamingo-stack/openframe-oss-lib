# Attachments and Upload Lifecycle

## Purpose

The Attachments and Upload Lifecycle sub-module separates the hub's standard chat-file contract from the OpenFrame Mingo and Fae host uploader contract.

## Hub Attachment Contract

`ChatAttachment` identifies a stored file with `storagePath`, `viewToken`, `contentType`, and `fileName`. `filePartOfAttachment` turns it into a standard `file` part whose URL uses the view proxy. `attachmentOfFilePart` validates the bucket marker, token, and `chat/<uuid>/<filename>` path before reconstructing an attachment. Signed storage URLs must not be exposed to the message model.

The hub contract allows up to 25 MiB and five files, and excludes SVG because inline SVG can execute script. Its supported image MIME types are JPEG, PNG, WebP, and GIF; MP4, WebM, and QuickTime video are also listed.

## OpenFrame Profiles

Mingo and Fae use `OpenFrameAttachmentProfile`. Both default to 20 MiB per file, 10 files per message, and 20 files per chat. Fae accepts images, PDF, and text formats and places its tray above the composer. Mingo additionally accepts DOCX and XLSX, places the tray below the composer, and displays token estimates. Archives and video remain disabled by default.

## Upload State Machine

```mermaid
flowchart LR
    Draft["Create Upload"] --> Uploading["Uploading"]
    Uploading --> Scanning["Scanning"]
    Scanning --> Ready["Ready"]
    Scanning --> Blocked["Blocked"]
    Scanning --> Failed["Failed"]
    Draft --> Failed
```

`OpenFrameAttachmentUploader` is implemented by the host. The library calls `createUpload`, performs the presigned PUT without cookies or bearer headers, calls `completeUpload`, and polls `getStatuses` until ready, blocked, or failed. Optional `deleteUpload` removes abandoned drafts. Each operation receives an `AbortSignal`.

## Error Handling

Stable codes include `TOO_LARGE`, `EMPTY_FILE`, `TYPE_NOT_ALLOWED`, `CHAT_LIMIT`, `MESSAGE_LIMIT`, `UNREADABLE`, `TEXT_TOO_LONG`, `BLOCKED`, and `UPLOAD_FAILED`. `OpenFrameAttachmentUploadError` carries a code suitable for a file tile. Unknown backend failures are shown as `UPLOAD_FAILED`.
