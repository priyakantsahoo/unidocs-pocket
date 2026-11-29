# Unidocs Pocket

An offline Android document manager for Android 8.0 and newer. The approved mobile interface is bundled with the APK. Android handles document picking, file access, viewing and sharing. The app has no network permission or backend dependency.

## Try the first build

1. Install the debug APK on your phone. Each launch opens Welcome. Tap **Get started → Add documents**.
2. Choose **Import files** to keep a local copy, or **Connect a folder** to index a folder and its subfolders in place. The system picker controls access. Choose individual documents from Downloads when Android prevents connecting its root.
3. Import the fictional [attachment.pdf](app/src/test/resources/attachment.pdf). Turn on airplane mode and search for **cobalt lantern**. The matching PDF should show an excerpt. Open **Document details** to see the automatic **Invoice** label and search coverage.
4. Open **Folders → Categories → Invoice** to browse by purpose. Use **Organize** on a document to file it in any number of logical folders. Folder changes preserve the original file.
5. Use a file’s menu to share it or save a copy. From another app, share a supported attachment to **Unidocs Pocket**, or choose the **Unidocs Pocket** destination in an Android save picker.

Pocket checks connected folders and device scanning sources when the app returns to the foreground. It also requests a periodic offline background check every 15 minutes. With device scanning enabled, Android media-provider changes can trigger an earlier check. Battery restrictions may delay jobs, and force-stopping Pocket suspends them until it is opened again. A missing linked file retains its library entry and folder assignments. Imports are stored in the private app inbox. Uninstalling the app removes that inbox and catalog. Use **Save a copy to…** for files you want to keep independently.

## Smart Inbox and duplicate review

Open **Library → Smart Inbox** to review newly discovered documents by source folder. Long-press a document, select others, and choose **Mark reviewed** or **Move to folder**. Filing a document also marks it reviewed. On upgrade, existing library entries start as reviewed.

**Ignore folder** hides a physical source folder and its subfolders from the library, search, and duplicate review. Scans skip those folders. The originals, favorites and logical folder assignments stay in place. Use **Ignored folders → Restore** to include the folder again.

Open **Library → Duplicate review** to check available files locally. Pocket compares SHA-256 fingerprints, including files with different names. Choose the copy to keep, review the paths, and confirm before removing other copies. Pocket rechecks contents and storage access before deletion and reports any copies it could not safely remove.

## Favorites, sorting and selection

Tap a star beside a document to add it to **Favorites**. Tap the filled star to remove it. Favorites and opening history are stored on this phone.

The default order shows documents you have yet to open in Pocket, newest document date first, followed by opened documents, most recently opened first. Pocket records an opening when you choose a viewer from **Open**. The library preview makes room for both groups.

Use the sort control above a document list to order by name, document date, file size or document type, in either direction. Pocket remembers this choice across lists and launches. Recently Added contains the five most recent additions to Pocket.

Document dates use the embedded last-save timestamp in PDF, DOCX, XLSX and PPTX files, then their embedded creation timestamp, then the source file’s last-modified time. Details show which date supplied the value. Pocket omits missing dates from lists and details. Undated files sort after dated files in either direction. After an upgrade, Pocket checks existing accessible files in the background. For older inbox copies without an embedded date, importing the original again can supply a missing source timestamp.

Press and hold a document or choose **Select documents** from a file’s menu. The pressed file starts selected. Check individual files or use **Select all**. **Move to folder** accepts an existing or new Pocket folder. From within a folder it preserves unrelated memberships. From the library, search or a category it assigns the destination as the only Pocket folder. File storage locations stay the same.

**Delete** shows the selected names and locations before confirmation. For imported files it deletes the Pocket copy. For connected and device-scanned documents it deletes the original when write access is available. Reconnect older read-only folder grants to authorize changes. Failed files remain listed with a reason. Opening, organizing and sharing are available as accessible icon buttons in document details and the context menu.

## Optional device-wide scan

On Android 11 or newer, choose **+ → Scan my device → Continue to Settings**, enable **Allow access to manage all files**, then return to Pocket. Pocket discovers supported documents in shared storage, including Downloads, Documents, mounted shared volumes and accessible Android/media folders. The scan reads originals in place. The folder picker and imports work independently.

Android grants broad read/write access through this setting. Automatic scans read files in place. Deleting a source file requires a separate confirmation. It excludes Android/data, Android/obb, other private Android directories and symbolic links. Use **Device sources → Refresh library** to rescan. **Stop device scanning** forgets entries found only through the scan, including their indexed text and folder memberships. It preserves originals, inbox copies and connected folders. The separate Android permission settings button lets you revoke the system grant.

## Classification and search

SQLite FTS4 indexes filenames, purpose labels and extracted text. Queries match word prefixes. Rules recognize Finance, Identity, Letters, Articles, Education, Legal, and Travel. Finance also groups invoices and receipts. Travel groups tickets and bookings. Existing indexed text is reclassified after upgrade and manual choices take precedence. Document details show metadata, while matching excerpts appear in search results. A match needs a heading or filename cue and supporting text. A manual label change takes priority on subsequent scans.

| File format | Content search in 0.1.7 |
| --- | --- |
| Text PDF | Embedded, extractable text, up to the first 300 pages |
| DOCX, XLSX, PPTX | Office XML content, including shared spreadsheet strings and slide text |
| Markdown, HTML | Markdown content and visible HTML text |
| DOC, XLS, PPT, image-only or protected PDF | Filename search and manual labeling |

Pocket skips plain-text files, including .txt system logs. Updating removes their previous catalog and search entries. Previously imported TXT copies can still be read from **Android Files → Unidocs Pocket**.

Indexing runs on a background worker. It limits extraction to 64 MiB files, 4 MiB HTML inputs, and one million characters per document. Coverage appears in document details. Scans with no text layer require OCR, which is outside this build.

## Build and verify

Use JDK 17 and Android SDK platform 35. The project includes a Gradle wrapper.

```sh
./gradlew assembleDebug testDebugUnitTest
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Gradle signs the debug build with the local Android debug keystore. Subsequent in-place test updates require the same signing key. No signing keys are tracked.

The [approved UX prototype](design/README.md) remains available for comparison. The installed app starts with an empty library and uses actual system storage, share intents and a writable Android document provider.
