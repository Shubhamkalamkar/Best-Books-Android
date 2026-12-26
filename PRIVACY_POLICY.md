# Privacy Policy

**Effective Date:** 2026-12-26 *(Last updated: 2026-12-26)*

**shubhamkalamkar** built the **PDF Suite: Reader, Sign & Docs** app (`com.shubham.sppuguru`) as a Free app. This SERVICE is provided by shubhamkalamkar at no cost and is intended for use as is.

This page is used to inform visitors regarding my policies on the collection, use, and disclosure of Personal Information if anyone decides to use my Service.

If you choose to use my Service, then you agree to the practices described in this policy. I do not collect, store, sell, or share your personal information or documents with any third party.

---

## Information Collection, Permissions, and Use

**PDF Suite: Reader, Sign & Docs** opens, views, signs, scans, converts, and manages your documents **100% offline** directly on your device.

- **No Internet Permission:** The app does **not** request `INTERNET` or `ACCESS_NETWORK_STATE` permissions. Your files, signatures, and notes never leave your device and are never uploaded to any developer or third-party server.
- **No Broad Storage Permission Required:** The app does **not** request `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, or `MANAGE_EXTERNAL_STORAGE`. Files are accessed only when you explicitly choose them using Android's built-in file picker (Storage Access Framework) or open/share a file with the app via **Open with** / **Share** (`FLAG_GRANT_READ_URI_PERMISSION`).
- **No Camera Runtime Permission Required:** When you explicitly use **Scan to PDF**, the app launches your device's built-in Camera app using a temporary `FileProvider` URI inside the app cache so you can capture a document photo and convert it to PDF locally.
- **No Account or Sign-In:** The app requires no registration, login, phone number, or email address.
- **No Ads or Tracking SDKs:** The app contains no advertising SDKs, no Firebase, no analytics libraries, and no crash reporting telemetry.

---

## Local Data Storage

All app data stays strictly on your device inside app-private storage and is never transmitted to any developer server:

- **Recent & Starred Documents:** File URIs, display names, file sizes, page/sheet/slide counts, last-opened timestamps, starred status, and last-read PDF page position are saved locally in `SharedPreferences` (up to 60 items). When you open a document from another app (such as WhatsApp, Telegram, or Email) that grants only temporary read access, a local copy may be cached inside the app's private storage (`recent_docs/`, max 40 MB per file / 150 MB total) so you can reopen it later from **Recents**. Removing an item from **Recents** or clearing the list deletes its cached copy; choosing **Delete from Phone** permanently deletes the original file via Android's document provider only after your confirmation.
- **Saved Signature (Optional):** If you choose **Remember signature for reuse** in Sign PDF Studio, your drawn signature image (`saved_signature.png`) is stored locally in the app's private internal storage so you can reuse it offline.
- **Temporary Cache Files:** Temporary camera scan photos and local HTML previews used to render Word, Excel, CSV, and PowerPoint files are stored in the app's private cache directory (`office_preview.html` is deleted when the viewer closes).
- **Exported Files:** When you save/export PDFs or text files, they are written to the location you select using Android's system save dialog. When you use **PDF to Images**, exported PNG pages are saved to `Pictures/PDFSuite` on your device.

You can clear your recent list inside the app at any time, or clear all app data (including any saved signature) from your Android **Settings → Apps → PDF Suite → Storage**.

*(Note: Standard Android device backup may include app preferences if Auto Backup is enabled in your device settings. You can manage this in your phone's backup settings.)*

---

## On-Device Rendering, Text-to-Speech, Printing & Sharing

- **Document Preview:** Word (`.docx`), Excel (`.xlsx`, `.xls`), CSV/TSV, and PowerPoint (`.pptx`) previews are rendered offline using Android's `WebView` with network loading explicitly blocked.
- **Read Aloud (Text-to-Speech):** Uses your device's built-in Text-to-Speech engine locally when you tap **Read Aloud**.
- **Print & Share:** Printing uses Android's built-in Print framework (`PrintManager`), and sharing uses Android's system Share sheet (`ACTION_SEND`) only when you explicitly choose to share a file with another app.

---

## Log Data

**PDF Suite: Reader, Sign & Docs** does not collect log data, analytics, crash telemetry, IP addresses, device identifiers, or advertising identifiers.

---

## Children's Privacy

I do not knowingly collect personally identifiable information from children. Because the app requires no sign-in, has no internet permission, and collects no personal data, no personal information from users of any age is gathered or stored by the developer.

---

## Changes to This Privacy Policy

I may update this Privacy Policy from time to time. Thus, you are advised to review this page periodically for any changes. I will notify you of any changes by posting the new Privacy Policy on this page.

This policy is effective as of **2026-12-26** (Last updated: **2026-12-26**).

---

## Contact Us

If you have any questions or suggestions about this Privacy Policy, do not hesitate to contact me at **shubhamkalamkar0101@gmail.com**.
