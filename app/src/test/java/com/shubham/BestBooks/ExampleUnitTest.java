package com.shubham.BestBooks;

import com.shubham.BestBooks.models.PdfDocumentItem;
import com.shubham.BestBooks.storage.RecentFileCache;
import com.shubham.BestBooks.storage.RecentPdfStore;
import com.shubham.BestBooks.utils.SpreadsheetHelper;
import com.shubham.BestBooks.utils.XlsBiffParser;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ExampleUnitTest {

    @Test
    public void formatFileSize_formatsBytesKbAndMb() {
        assertEquals("", RecentPdfStore.formatFileSize(-1));
        assertEquals("512 B", RecentPdfStore.formatFileSize(512));
        assertEquals("2.0 KB", RecentPdfStore.formatFileSize(2048));
        assertEquals("1.5 MB", RecentPdfStore.formatFileSize(1572864));
    }

    @Test
    public void detectDocType_classifiesPdfOfficeAndTextFiles() {
        assertEquals(PdfDocumentItem.TYPE_PDF, RecentPdfStore.detectDocType("application/pdf", "notes.pdf"));
        assertEquals(PdfDocumentItem.TYPE_DOCX, RecentPdfStore.detectDocType(null, "resume.docx"));
        assertEquals(PdfDocumentItem.TYPE_DOCX, RecentPdfStore.detectDocType("application/msword", "letter.doc"));
        assertEquals(PdfDocumentItem.TYPE_XLSX, RecentPdfStore.detectDocType(null, "budget.xlsx"));
        assertEquals(PdfDocumentItem.TYPE_XLSX, RecentPdfStore.detectDocType("application/vnd.ms-excel", "sheet.xls"));
        assertEquals(PdfDocumentItem.TYPE_PPTX, RecentPdfStore.detectDocType(null, "deck.pptx"));
        assertEquals(PdfDocumentItem.TYPE_PPTX, RecentPdfStore.detectDocType("application/vnd.ms-powerpoint", "slides.ppt"));
        assertEquals(PdfDocumentItem.TYPE_PPTX, RecentPdfStore.detectDocType("application/mspowerpoint", "talk.ppsx"));
        assertEquals(PdfDocumentItem.TYPE_TEXT, RecentPdfStore.detectDocType("text/plain", "readme.txt"));
        assertEquals(PdfDocumentItem.TYPE_TEXT, RecentPdfStore.detectDocType("application/json", "config.json"));
        assertEquals(PdfDocumentItem.TYPE_TEXT, RecentPdfStore.detectDocType("application/xml", "layout.xml"));
        assertEquals(PdfDocumentItem.TYPE_TEXT, RecentPdfStore.detectDocType(null, "settings.yaml"));
        assertEquals(PdfDocumentItem.TYPE_TEXT, RecentPdfStore.detectDocType(null, "Main.java"));
        assertEquals(PdfDocumentItem.TYPE_CSV, RecentPdfStore.detectDocType(null, "data.csv"));
        assertEquals(PdfDocumentItem.TYPE_CSV, RecentPdfStore.detectDocType("text/tab-separated-values", "table.tsv"));
        assertEquals(PdfDocumentItem.TYPE_TEXT, RecentPdfStore.detectDocType(null, "notes.md"));
        assertEquals(PdfDocumentItem.TYPE_PDF, RecentPdfStore.detectDocType(null, "unknown"));
    }

    @Test
    public void detectKnownDocType_returnsNullForUnknownTypes() {
        assertNull(RecentPdfStore.detectKnownDocType("application/octet-stream", "archive.zip"));
        assertNull(RecentPdfStore.detectKnownDocType("application/octet-stream", "installer.apk"));
        assertNull(RecentPdfStore.detectKnownDocType("video/mp4", "clip.mp4"));
        assertEquals(PdfDocumentItem.TYPE_DOCX, RecentPdfStore.detectKnownDocType(null, "macro.docm"));
        assertEquals(PdfDocumentItem.TYPE_XLSX, RecentPdfStore.detectKnownDocType(null, "sheet.xlsm"));
        assertEquals(PdfDocumentItem.TYPE_PPTX, RecentPdfStore.detectKnownDocType(null, "deck.pps"));
        assertEquals(PdfDocumentItem.TYPE_TEXT, RecentPdfStore.detectKnownDocType(null, "config.toml"));
    }

    @Test
    public void detectDocTypeFromHeader_identifiesPdfTextAndRejectsBinary() {
        byte[] pdf = "%PDF-1.7\n1 0 obj\n".getBytes(StandardCharsets.US_ASCII);
        assertEquals(PdfDocumentItem.TYPE_PDF, OpenFileRouterActivity.detectDocTypeFromHeader(pdf, pdf.length));

        byte[] json = "  {\"hello\": \"world\"}".getBytes(StandardCharsets.UTF_8);
        assertEquals(PdfDocumentItem.TYPE_TEXT, OpenFileRouterActivity.detectDocTypeFromHeader(json, json.length));

        byte[] xml = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, '<', 'r', 'o', 'o', 't', '/', '>'};
        assertEquals(PdfDocumentItem.TYPE_TEXT, OpenFileRouterActivity.detectDocTypeFromHeader(xml, xml.length));

        byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        assertNull(OpenFileRouterActivity.detectDocTypeFromHeader(png, png.length));

        byte[] binary = new byte[]{'A', 'B', 0x00, 'C', 'D'};
        assertNull(OpenFileRouterActivity.detectDocTypeFromHeader(binary, binary.length));
    }

    @Test
    public void spreadsheetHelper_parsesCsvTsvXmlAndHtmlTables() throws Exception {
        String csv = "\uFEFFName,Note,Amount\r\n\"Shah, A.\",\"Said \"\"Hi\"\"\nLine 2\",1250.5\r\nRavi,OK,300";
        SpreadsheetHelper.ParsedSheet csvSheet = SpreadsheetHelper.parseDelimitedText(csv, (char) 0, "Sales");
        assertEquals("Sales", csvSheet.name);
        assertEquals(3, csvSheet.rows.size());
        assertEquals("Shah, A.", csvSheet.rows.get(1).get(0));
        assertEquals("Said \"Hi\"\nLine 2", csvSheet.rows.get(1).get(1));
        assertEquals("1250.5", csvSheet.rows.get(1).get(2));

        String semiCsv = "Item;Qty;Price\nPen;2;10\nBook;1;250";
        SpreadsheetHelper.ParsedSheet semiSheet = SpreadsheetHelper.parseDelimitedText(semiCsv, (char) 0, "Euro");
        assertEquals(3, semiSheet.rows.get(0).size());
        assertEquals("Price", semiSheet.rows.get(0).get(2));

        String html = "<html><body><table><tr><th colspan='2'>Bank &amp; Statement</th></tr><tr><td>Rent</td><td>15000</td></tr></table></body></html>";
        assertTrue(SpreadsheetHelper.looksLikeHtmlTable(html));
        List<SpreadsheetHelper.ParsedSheet> htmlSheets = SpreadsheetHelper.parseHtmlTablesAsSheets(html);
        assertEquals(1, htmlSheets.size());
        assertEquals("Bank & Statement", htmlSheets.get(0).rows.get(0).get(0));
        assertEquals("15000", htmlSheets.get(0).rows.get(1).get(1));

        String xml = "<?xml version=\"1.0\"?><Workbook xmlns:ss=\"urn:schemas-microsoft-com:office:spreadsheet\">"
                + "<Worksheet ss:Name=\"Ledger\"><Table><Row><Cell><Data ss:Type=\"String\">Date</Data></Cell>"
                + "<Cell ss:Index=\"3\"><Data ss:Type=\"Number\">99</Data></Cell></Row></Table></Worksheet></Workbook>";
        assertTrue(SpreadsheetHelper.looksLikeSpreadsheetXml(xml));
        List<SpreadsheetHelper.ParsedSheet> xmlSheets = SpreadsheetHelper.parseSpreadsheetMlXml(xml.getBytes(StandardCharsets.UTF_8));
        assertEquals(1, xmlSheets.size());
        assertEquals("Ledger", xmlSheets.get(0).name);
        assertEquals("Date", xmlSheets.get(0).rows.get(0).get(0));
        assertEquals("", xmlSheets.get(0).rows.get(0).get(1));
        assertEquals("99", xmlSheets.get(0).rows.get(0).get(2));
    }

    @Test
    public void xlsBiffParser_readsOle2Biff8Workbook() throws Exception {
        byte[] wb = buildSyntheticBiff8Workbook();
        byte[] ole2 = wrapInMinimalOle2(wb);
        assertTrue(XlsBiffParser.isOle2Header(ole2));
        List<SpreadsheetHelper.ParsedSheet> sheets = XlsBiffParser.parse(ole2);
        assertEquals(1, sheets.size());
        SpreadsheetHelper.ParsedSheet s = sheets.get(0);
        assertEquals("Sales", s.name);
        assertEquals("Product", s.rows.get(0).get(0));
        assertEquals("Price", s.rows.get(0).get(1));
        assertEquals("Phone", s.rows.get(1).get(0));
        assertEquals("123.45", s.rows.get(1).get(1));
        assertEquals("42", s.rows.get(1).get(2));
        assertEquals("TRUE", s.rows.get(1).get(3));
        assertEquals("01 Jan 2025", s.rows.get(1).get(4));
    }

    @Test
    public void recentFileCache_buildsDeterministicSafeFileNames() {
        String a = RecentFileCache.buildCacheFileName("content://whatsapp/item/1", "My Report (Final)/v2.pdf");
        String b = RecentFileCache.buildCacheFileName("content://whatsapp/item/1", "My Report (Final)/v2.pdf");
        String c = RecentFileCache.buildCacheFileName("content://whatsapp/item/2", "My Report (Final)/v2.pdf");
        assertEquals(a, b);
        assertTrue(!a.equals(c));
        assertTrue(a.endsWith(".pdf"));
        assertTrue(!a.contains(" "));
        assertTrue(!a.contains("/"));
    }

    private static byte[] buildSyntheticBiff8Workbook() throws Exception {
        ByteArrayOutputStream globals = new ByteArrayOutputStream();
        writeBiffRec(globals, 0x0809, new byte[]{0x00, 0x06, 0x05, 0x00, 0, 0, 0, 0}); // BOF globals BIFF8
        writeBiffRec(globals, 0x00E0, new byte[]{0, 0, 0, 0}); // XF 0: General
        writeBiffRec(globals, 0x00E0, new byte[]{0, 0, 14, 0}); // XF 1: Built-in Date (14)

        // SST with 3 compressed ASCII strings: "Product", "Price", "Phone"
        ByteArrayOutputStream sst = new ByteArrayOutputStream();
        writeLe32(sst, 3);
        writeLe32(sst, 3);
        writeXlStr16(sst, "Product");
        writeXlStr16(sst, "Price");
        writeXlStr16(sst, "Phone");

        // Placeholder BOUNDSHEET with dummy offset, patched once globals size is known
        byte[] nameBytes = "Sales".getBytes(StandardCharsets.ISO_8859_1);
        byte[] bsData = new byte[8 + nameBytes.length];
        bsData[5] = 0x00; // worksheet
        bsData[6] = (byte) nameBytes.length;
        bsData[7] = 0x00; // compressed
        System.arraycopy(nameBytes, 0, bsData, 8, nameBytes.length);

        byte[] sstBytes = sst.toByteArray();
        int globalsPrefixSize = globals.size();
        int sheetOffset = globalsPrefixSize + (4 + bsData.length) + (4 + sstBytes.length) + 4; // + EOF
        ByteBuffer.wrap(bsData).order(ByteOrder.LITTLE_ENDIAN).putInt(0, sheetOffset);

        writeBiffRec(globals, 0x0085, bsData); // BOUNDSHEET
        writeBiffRec(globals, 0x00FC, sstBytes); // SST
        writeBiffRec(globals, 0x000A, new byte[0]); // EOF globals

        // Worksheet stream
        writeBiffRec(globals, 0x0809, new byte[]{0x00, 0x06, 0x10, 0x00, 0, 0, 0, 0}); // BOF sheet
        writeLabelSst(globals, 0, 0, 0);
        writeLabelSst(globals, 0, 1, 1);
        writeLabelSst(globals, 1, 0, 2);

        ByteBuffer numBuf = ByteBuffer.allocate(14).order(ByteOrder.LITTLE_ENDIAN);
        numBuf.putShort((short) 1).putShort((short) 1).putShort((short) 0).putDouble(123.45);
        writeBiffRec(globals, 0x0203, numBuf.array()); // NUMBER

        ByteBuffer rkBuf = ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN);
        rkBuf.putShort((short) 1).putShort((short) 2).putShort((short) 0).putInt((42 << 2) | 0x02);
        writeBiffRec(globals, 0x027E, rkBuf.array()); // RK int 42

        writeBiffRec(globals, 0x0205, new byte[]{1, 0, 3, 0, 0, 0, 1, 0}); // BOOLERR TRUE at (1,3)

        // Excel serial date 45658 = 2025-01-01
        ByteBuffer dateBuf = ByteBuffer.allocate(14).order(ByteOrder.LITTLE_ENDIAN);
        dateBuf.putShort((short) 1).putShort((short) 4).putShort((short) 1).putDouble(45658.0);
        writeBiffRec(globals, 0x0203, dateBuf.array()); // NUMBER with date XF 1

        writeBiffRec(globals, 0x000A, new byte[0]); // EOF sheet
        return globals.toByteArray();
    }

    private static byte[] wrapInMinimalOle2(byte[] workbook) {
        // Put workbook directly in regular FAT sectors (>= 4096 bytes padded) so MiniFAT isn't required
        int secSize = 512;
        int wbSectors = Math.max(8, (workbook.length + secSize - 1) / secSize);
        int totalSectors = 2 + wbSectors; // 0 = FAT, 1 = Directory, 2.. = Workbook
        ByteBuffer out = ByteBuffer.allocate(secSize * (1 + totalSectors)).order(ByteOrder.LITTLE_ENDIAN);

        // Header (512 bytes)
        out.put(new byte[]{(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1});
        out.putShort(24, (short) 0x003E);
        out.putShort(26, (short) 0x0003); // v3
        out.putShort(28, (short) 0xFFFE); // little-endian
        out.putShort(30, (short) 9);      // sector size 512
        out.putShort(32, (short) 6);      // mini sector size 64
        out.putInt(44, 1);                // 1 FAT sector
        out.putInt(48, 1);                // first Dir sector = 1
        out.putInt(56, 4096);             // miniStreamCutoff
        out.putInt(60, 0xFFFFFFFE);       // firstMiniFatSector = ENDOFCHAIN
        out.putInt(64, 0);                // numMiniFatSectors
        out.putInt(68, 0xFFFFFFFE);       // firstDifatSector = ENDOFCHAIN
        out.putInt(72, 0);                // numDifatSectors
        out.putInt(76, 0);                // DIFAT[0] = FAT sector 0
        for (int i = 1; i < 109; i++) out.putInt(76 + i * 4, 0xFFFFFFFF);

        // Sector 0: FAT
        int fatOff = secSize;
        out.putInt(fatOff, 0xFFFFFFFD);       // sector 0 = FATSECT
        out.putInt(fatOff + 4, 0xFFFFFFFE);   // sector 1 = Directory ENDOFCHAIN
        for (int i = 0; i < wbSectors; i++) {
            int cur = 2 + i;
            int next = (i == wbSectors - 1) ? 0xFFFFFFFE : (cur + 1);
            out.putInt(fatOff + cur * 4, next);
        }
        for (int i = totalSectors; i < 128; i++) out.putInt(fatOff + i * 4, 0xFFFFFFFF);

        // Sector 1: Directory (Entry 0 = Root, Entry 1 = Workbook)
        int dirOff = secSize * 2;
        writeDirEntry(out, dirOff, "Root Entry", 5, 0xFFFFFFFE, 0);
        writeDirEntry(out, dirOff + 128, "Workbook", 2, 2, workbook.length);

        // Sector 2..: Workbook stream
        out.position(secSize * 3);
        out.put(workbook);
        return out.array();
    }

    private static void writeDirEntry(ByteBuffer buf, int off, String name, int type, int startSec, int size) {
        byte[] utf16 = (name + "\0").getBytes(StandardCharsets.UTF_16LE);
        for (int i = 0; i < utf16.length; i++) buf.put(off + i, utf16[i]);
        buf.putShort(off + 64, (short) utf16.length);
        buf.put(off + 66, (byte) type);
        buf.putInt(off + 116, startSec);
        buf.putInt(off + 120, size);
    }

    private static void writeBiffRec(ByteArrayOutputStream out, int id, byte[] data) {
        out.write(id & 0xFF);
        out.write((id >> 8) & 0xFF);
        out.write(data.length & 0xFF);
        out.write((data.length >> 8) & 0xFF);
        out.write(data, 0, data.length);
    }

    private static void writeLabelSst(ByteArrayOutputStream out, int row, int col, int sstIdx) {
        ByteBuffer b = ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) row).putShort((short) col).putShort((short) 0).putInt(sstIdx);
        writeBiffRec(out, 0x00FD, b.array());
    }

    private static void writeXlStr16(ByteArrayOutputStream out, String s) {
        byte[] raw = s.getBytes(StandardCharsets.ISO_8859_1);
        out.write(raw.length & 0xFF);
        out.write((raw.length >> 8) & 0xFF);
        out.write(0x00); // compressed
        out.write(raw, 0, raw.length);
    }

    private static void writeLe32(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
        out.write((v >> 16) & 0xFF);
        out.write((v >> 24) & 0xFF);
    }
}
