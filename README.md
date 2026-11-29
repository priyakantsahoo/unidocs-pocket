# Unidocs Pocket

An offline Android document manager for Android 8.0 and newer. The approved mobile interface is bundled with the APK. Android handles document picking, file access, viewing and sharing. The app has no network permission or backend dependency.

## Try the first build

1. Install the debug APK on your phone. On first launch, tap **Get started → Add documents**.
2. Choose **Import files** to keep a local copy, or **Connect a folder** to index a folder and its subfolders in place. The system picker controls access. Choose individual documents from Downloads when Android prevents connecting its root.
3. Import the fictional [attachment.pdf](app/src/test/resources/attachment.pdf). Turn on airplane mode and search for **cobalt lantern**. The matching PDF should show an excerpt. Open **Document details** to see the automatic **Invoice** label and its explanation.
4. Open **Folders → Automatic labels → Invoice** to browse by purpose. Use **Organize** on a document to file it in any number of logical folders. Folder changes preserve the original file.
5. Use a file’s menu to share it or save a copy. From another app, share a supported attachment to **Unidocs Pocket**, or choose the **Unidocs Pocket** destination in an Android save picker.

Pocket checks connected folders and device scanning sources when the app returns to the foreground. It also requests a periodic offline background check every 15 minutes. With device scanning enabled, Android media-provider changes can trigger an earlier check. Battery restrictions may delay jobs, and force-stopping Pocket suspends them until it is opened again. A missing linked file retains its library entry and folder assignments. Imports are stored in the private app inbox. Uninstalling the app removes that inbox and catalog. Use **Save a copy to…** for files you want to keep independently.

## Optional device-wide scan

On Android 11 or newer, choose **+ → Scan my device → Continue to Settings**, enable **Allow access to manage all files**, then return to Pocket. Pocket discovers supported documents in shared storage, including Downloads, Documents, mounted shared volumes and accessible Android/media folders. The scan reads originals in place. The folder picker and imports work independently.

Android grants broad read/write access through this setting. Pocket only opens scanned source files for reading. It excludes Android/data, Android/obb, other private Android directories and symbolic links. Use **Device sources → Refresh library** to rescan. **Stop device scanning** forgets entries found only through the scan, including their indexed text and folder memberships. It preserves originals, inbox copies and connected folders. The separate Android permission settings button lets you revoke the system grant.

## Classification and search

SQLite FTS4 indexes filenames, purpose labels and extracted text. Queries match word prefixes. The four rule-based purpose labels are Invoice, Receipt, Booking and Ticket. A match needs a heading or filename cue and supporting text. A manual label change takes priority on subsequent scans.

| File format | Content search in 0.1.2 |
| --- | --- |
| Text PDF | Embedded, extractable text, up to the first 300 pages |
| DOCX, XLSX, PPTX | Office XML content, including shared spreadsheet strings and slide text |
| TXT, Markdown, HTML | Plain text and visible HTML text |
| DOC, XLS, PPT, image-only or protected PDF | Filename search and manual labeling |

Indexing runs on a background worker. It limits extraction to 64 MiB files, 4 MiB HTML inputs, and one million characters per document. Coverage appears in document details. Scans with no text layer require OCR, which is outside this build.

## Build and verify

Use JDK 17 and Android SDK platform 35. The project includes a Gradle wrapper.

```sh
./gradlew assembleDebug testDebugUnitTest
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Gradle signs the debug build with the local Android debug keystore. Subsequent in-place test updates require the same signing key. No signing keys are tracked.

The [approved UX prototype](design/README.md) remains available for comparison. The installed app starts with an empty library and uses actual system storage, share intents and a writable Android document provider.
