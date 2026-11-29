# Unidocs Pocket · Android UX prototype

Open `index.html` in a browser. All assets are local. The prototype starts on the welcome screen and uses twelve fictional documents. Library changes persist in the current browser when local storage is available. The device icon at the top right opens sample sources, Android handoff previews and the welcome screen.

## Walkthrough

| Task | Try it |
| --- | --- |
| Browse the library | Tap **Get started**, choose **PDF**, then open a document for its location, size, logical folders and search coverage. Swipe the format strip to reach Text, Markdown and HTML. |
| Retrieve a document by content | Search for **wayfinding**. Two matches include the relevant text. Filter by Markdown to narrow the result to the meeting notes. |
| Organize across locations | Open a document’s ⋮ menu, choose **Organize**, and assign two folders. In **Folders**, rename a collection or remove it. Removing the last membership returns the document to **Unfiled**. |
| Import a local copy | Tap **+**, then **Import files**. Save the sample to the Pocket inbox and optionally choose a folder. Repeat to see the duplicate state. |
| Receive or save from another app | Open the device icon. **Share to Pocket** previews an incoming attachment. **Save to Pocket from another app** models a system picker save to the Pocket inbox. A native provider would put that file directly in Unfiled. |
| Send or export | The ⋮ menu offers **Share a copy** for the Android Sharesheet and **Save a copy to…** for the system destination picker. Both end at a labeled handoff preview. |

## Decisions for the Android build

**Source coverage.** Start an empty installation with **Connect a folder** and **Import files**. Connected folders index documents in place. Incoming shares become durable local copies in the Pocket inbox. Show connected locations, last scan time and a reconnect action. Keep folder assignments across temporary permission loss. Android limits directory access to user-selected locations and restricts root folders including Downloads on Android 11 and later. [Android shared documents](https://developer.android.com/training/data-storage/shared/documents-files)

**Search coverage.** Publish filename and type immediately, then index readable text in the background. Prioritize TXT, Markdown, HTML, PDFs with embedded text, and modern Office formats. Show **Filename only** for scanned PDFs, protected files and unsupported legacy content. Resume interrupted indexing and update changed files. OCR can follow once basic extraction is dependable.

**Duplicate handling.** Compare the contents of incoming copies. An exact match should offer the existing entry and its folders. A changed attachment with the same name should offer a separate version. Repeated shares and interrupted saves must finish without creating extra entries.

**Logical folders and recovery.** Store folder memberships separately from source locations. Include local export and restore of collections and inbox copies before users depend on Pocket as their only archive. Clearly identify which linked originals a backup includes. Prioritize opening documents in a compatible viewer, bulk filing and accessible touch targets. Document editing is outside this design.

**Android integration.** Receive single and multiple supported files through share intents. Share a content URI with temporary read access through the system Sharesheet. Offer Pocket inbox as a writable system destination through a DocumentsProvider for apps that use Android’s save picker. A sender controls its own menu, so keep the share-target route available as well. [Receive shared files](https://developer.android.com/develop/ui/compose/sharing/receive) · [Android Sharesheet](https://developer.android.com/develop/ui/compose/sharing/send) · [Document providers](https://developer.android.com/guide/topics/providers/create-document-provider)

## Validation boundary

This is a mobile browser UX prototype. Its search runs over sample text and its Android handoffs use fixtures. Native storage grants, parsing, on-device indexing performance, app-to-app transfer, durable inbox storage and restore still require implementation and Android device testing.
