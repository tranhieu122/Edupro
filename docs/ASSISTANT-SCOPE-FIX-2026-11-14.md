# Assistant scope audit — 2026-11-14

## Root cause before the fix

- The workspace selected the global endpoint whenever `session` was null. It did not keep an independent `currentDocumentId`, so it could not prove that the selected session belonged to the document currently being asked about.
- Global-corpus history rows and single-document sessions shared the same session DTO. Selecting a global history row could therefore make a later message use the document-session endpoint even though the original exchange was global.
- `AssistantQueryRouter` inferred the effective scope from a nullable `documentId` and scoped phrases. That mixed intent classification with the security boundary.
- Document retrieval filtered by index id, but there was no final defensive check that every returned chunk belonged to an index whose `document_id` matched the session document.
- Global history stored evidence from multiple documents while citation rendering derived document metadata from the message's first index. A citation could therefore be labelled or opened as the wrong document.
- The floating widget always used global chat. This is kept as an explicit design choice: the widget is GLOBAL, while “Hỏi về tài liệu này” opens the document workspace and creates an authenticated document session.

## Required invariants

1. Endpoint and authenticated backend state establish `GLOBAL`, `DOCUMENT`, or `PRIVATE_FILE` before intent routing.
2. A DOCUMENT request obtains `documentId` only from the owner-scoped session.
3. A DOCUMENT session can retrieve only chunks joined to the current index of that session's document.
4. A GLOBAL request never receives a document id from stale UI state.
5. A PRIVATE_FILE request never calls public-corpus retrieval.
6. Citation metadata and files are resolved from each cited chunk's own index.
