# Unidocs Pocket

An offline Android document manager for Android 8.0 and newer. The approved mobile interface is bundled with the APK. Android handles document picking, file access, viewing and sharing. The app has no network permission or backend dependency.

## Try the first build

1. Install the debug APK on your phone. Each launch opens Welcome. Tap **Get started → Add documents**.
2. Choose **Import files** to keep a local copy, or **Connect a folder** to index a folder and its subfolders in place. The system picker controls access. Choose individual documents from Downloads when Android prevents connecting its root.
3. Import the fictional [attachment.pdf](app/src/test/resources/attachment.pdf). Turn on airplane mode and search for **cobalt lantern**. The matching PDF should show an excerpt. Open **Document details** to see the automatic **Invoice** label and search coverage.
4. Open **Folders → Categories → Invoice** to browse by purpose. Use **Organize** on a document to file it in any number of logical folders. Folder changes preserve the original file.
5. Use a file’s menu to share it or save a copy. From another app, share a supported attachment to **Unidocs Pocket**, or choose the **Unidocs Pocket** destination in an Android save picker.

Pocket checks connected folders and device scanning sources when the app returns to the foreground. It also requests a periodic offline background check every 15 minutes. With device scanning enabled, Android media-provider changes can trigger an earlier check. Battery restrictions may delay jobs, and force-stopping Pocket suspends them until it is opened again. A missing linked file retains its library entry and folder assignments. Imports are stored in the private app inbox. Uninstalling the app removes that inbox and catalog. Use **Save a copy to…** for files you want to keep independently.

## Smart Scan

Tap **+ → Smart Scan**, point the camera at a page, and review the detected corners. Use the scanner preview to adjust the crop, rotate, choose a document filter, add pages or reorder them. Finish the scan to open **Save scan**. Edit the suggested filename, choose an existing Pocket folder, create one, or leave the PDF unfiled. Tap **Save** to copy the PDF and file it. The dialog closes once the file and folder assignment are saved. You can open the PDF and find it by name while text recognition is queued. The scanner uses Google Play services, which may download its scanner module on first use. Capture and text recognition run on the phone.

Pocket recognizes printed Latin-script text from the saved pages in the background. Search and classification use the recognized text. Document details show search coverage and offer **Retry text recognition** after a processing error. The exported PDF preserves the scanned page images. The OCR text lives in Pocket’s local search index.

### Background OCR and storage

Received-PDF recognition is opt-in. Android schedules a persisted job when battery and storage are healthy. It runs on Pocket’s indexing worker, one document and one rendered page at a time. A stopped job keeps its completed pages in SQLite. On resumption Pocket verifies the PDF content hash and restarts at page one if the file changed. The save worker stays available for new camera scans.

Received PDFs use a temporary private snapshot of up to 64 MiB. The first 300 pages and up to one million recognized characters per document can be indexed. On low-RAM devices or heaps of 128 MiB or less, OCR uses a 1,600-pixel maximum page edge. Other phones use 2,400 pixels. OCR recognizes printed Latin-script text. Smart Scan uses the same memory sizing and per-page checkpoints. After an interruption, OCR resumes with the first unfinished page. Camera scans are read directly from the saved PDF and retain their capture date.

**Device sources → Pocket database** shows the actual SQLite files and journals on the phone. They hold catalog metadata, extracted text and its full-text index. Completed OCR jobs discard their temporary page records. Scanned and imported PDFs are separate files in Pocket’s inbox, and connected source documents remain in their original locations.

## Smart Inbox and duplicate review

Tap the **Smart Inbox** tray icon in the Library header to review newly discovered documents by source folder. The badge shows how many documents are waiting. Long-press a document, select others, and choose **Mark reviewed** or **Move to folder**. Filing a document also marks it reviewed.

**Ignore folder** hides a physical source folder and its subfolders from the library, search, and duplicate review. Scans skip those folders. The originals, favorites and logical folder assignments stay in place. Use **Ignored folders → Restore** to include the folder again.

Pocket automatically checks available files for identical content during imports and source indexing. Document details list matching copies with their names and locations. Tap a copy to open its details. To remove extras, use the document menu and choose **Manage identical copies**. Pocket rechecks the files before confirmed deletion.

## Favorites, sorting and selection

Tap a star beside a document to add it to **Favorites**. Tap the filled star to remove it. Favorites and opening history are stored on this phone.

The default order shows documents you have yet to open in Pocket, newest creation date first, followed by opened documents, most recently opened first. Pocket records an opening when you choose a viewer from **Open**. The library preview makes room for both groups. In **New documents**, files without a known creation date follow dated files in name order. Smart Scan uses the capture time.

Use the sort control above a document list to order by name, document date, file size or document type, in either direction. Pocket remembers this choice across lists and launches.

Document dates use the embedded last-save timestamp in PDF, DOCX, XLSX and PPTX files, then their embedded creation timestamp, then the source file’s last-modified time. Details show which date supplied the value. Pocket omits missing dates from lists and details. Undated files sort after dated files in either direction. After an upgrade, Pocket checks existing accessible files in the background. For older inbox copies without an embedded date, importing the original again can supply a missing source timestamp.

Press and hold a document or choose **Select documents** from a file’s menu. The pressed file starts selected. Check individual files or use **Select all**. **Move to folder** accepts an existing or new Pocket folder. From within a folder it preserves unrelated memberships. From the library, search or a category it assigns the destination as the only Pocket folder. File storage locations stay the same.

**Delete** shows the selected names and locations before confirmation. For imported files it deletes the Pocket copy. For connected and device-scanned documents it deletes the original when write access is available. Reconnect older read-only folder grants to authorize changes. Failed files remain listed with a reason. Opening, organizing and sharing are available as accessible icon buttons in document details and the context menu.

## Optional device-wide scan

On Android 11 or newer, choose **+ → Scan my device → Continue to Settings**, enable **Allow access to manage all files**, then return to Pocket. Pocket discovers supported documents in shared storage, including Downloads, Documents, mounted shared volumes and accessible Android/media folders. The scan reads originals in place. The folder picker and imports work independently.

Android grants broad read/write access through this setting. Automatic scans read files in place. Deleting a source file requires a separate confirmation. It excludes Android/data, Android/obb, other private Android directories and symbolic links. Use **Device sources → Refresh library** to rescan. **Stop device scanning** forgets entries found only through the scan, including their indexed text and folder memberships. It preserves originals, inbox copies and connected folders. The separate Android permission settings button lets you revoke the system grant.

## Classification and search

Pocket classifies documents offline using filenames, headings and distinct supporting fields. It scores every category. Strong matches with a clear lead receive an automatic label. A filename alone, a close contest or several supporting fields without a clear title can produce a suggestion. Files without enough evidence remain unclassified.

Open **Library → Smart Inbox** to review a suggested label and its short explanation. **Accept** saves the suggestion. **Change** lets you choose any label, including **Unclassified**. Either choice marks the file reviewed and persists across rescans. **Mark reviewed** dismisses the current suggestion without applying a label.

Finance groups Invoice, Receipt, Bank statement, Payslip, Tax return and Insurance policy. Travel groups Ticket and Booking. Other categories include Identity, Letters, Articles, Education and Legal. After an upgrade, Pocket reassesses previously indexed content in the background. Newly uncertain matches can appear in Smart Inbox. Manual labels remain authoritative.

SQLite FTS4 indexes filenames, confirmed or automatic labels and extractable text. Searches match word prefixes. Document details show the reason for an automatic classification. Matched excerpts appear in search results.

| File format | Content search in 0.1.8 |
| --- | --- |
| Text PDF | Embedded, extractable text, up to the first 300 pages |
| DOCX, XLSX, PPTX | Office XML content, including shared spreadsheet strings and slide text |
| Markdown, HTML | Markdown content and visible HTML text |
| DOC, XLS, PPT, image-only or protected PDF | Filename search and filename-based suggestions |

Pocket skips plain-text files, including .txt system logs. Updating removes their previous catalog and search entries. Previously imported TXT copies can still be read from **Android Files → Unidocs Pocket**.

Indexing runs on a background worker. It limits extraction to 64 MiB files, 4 MiB HTML inputs, and one million characters per document. Coverage appears in document details. Camera PDFs created with Smart Scan use on-device OCR. For a received image-only PDF, open its details and tap **Recognize text**. This works for private imports, connected folders and accessible Downloads or WhatsApp documents discovered on the device. Recognition adds searchable text to Pocket and preserves the original PDF.

## Build and verify

Use JDK 17 and Android SDK platform 35. The project includes a Gradle wrapper.

```sh
./gradlew assembleDebug testDebugUnitTest
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Gradle signs the debug build with the local Android debug keystore. Subsequent in-place test updates require the same signing key. No signing keys are tracked.

The [approved UX prototype](design/README.md) remains available for comparison. The installed app starts with an empty library and uses actual system storage, share intents and a writable Android document provider.
