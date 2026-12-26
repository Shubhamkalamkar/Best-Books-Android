package com.shubham.BestBooks.utils;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.Base64;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * High-fidelity 100% offline OOXML renderer for .docx, .xlsx, and .pptx documents.
 * Preserves page layout, styles.xml defaults, nested tables, borderless layout tables,
 * colspan, shading, spacing, indentation, highlights, exact EMU image sizing, and page breaks.
 */
public final class OfficeParserHelper {

    private static final int MAX_ZIP_ENTRY_BYTES = 20 * 1024 * 1024;
    private static final int MAX_RAW_IMAGE_BYTES = 12 * 1024 * 1024;
    private static final int TARGET_IMAGE_MAX_PX = 1080;
    private static final double EMU_PER_CSS_PX = 9525.0; // 914400 EMU/in ÷ 96 px/in

    private static final Pattern NUMBER_PATTERN = Pattern.compile("(\\d+)");
    private static final Pattern CELL_COL_PATTERN = Pattern.compile("^([A-Z]+)");

    public static final class LegacyFormatException extends IOException {
        public LegacyFormatException(String message) {
            super(message);
        }
    }

    public static final class OfficeRenderResult {
        public final String html;
        public final String plainText;
        public final int itemCount;
        public final List<String> sheetNames;
        public final List<String> sheetHtmls;

        public OfficeRenderResult(
                String html,
                String plainText,
                int itemCount,
                List<String> sheetNames,
                List<String> sheetHtmls
        ) {
            this.html = html;
            this.plainText = plainText;
            this.itemCount = itemCount;
            this.sheetNames = sheetNames;
            this.sheetHtmls = sheetHtmls;
        }
    }

    private static final class DocxStyle {
        Boolean bold;
        Boolean italic;
        Boolean underline;
        String color;
        float sizePt;
        String align;
        String fontFamily;
        float spaceBeforePt = -1f;
        float spaceAfterPt = -1f;
        float lineHeight = 0f;
    }

    private static final class TableCtx {
        final StringBuilder html = new StringBuilder();
        final List<Integer> gridCols = new ArrayList<>();
        boolean hasVisibleBorders = true;
        boolean explicitBordersSet = false;
        int cellCountInRow = 0;
    }

    private static final class PageLayoutMeta {
        int pageWidthPx = 794;
        int pageHeightPx = 1123;
        int padTopPx = 48;
        int padRightPx = 54;
        int padBottomPx = 48;
        int padLeftPx = 54;
        boolean titlePg = false;
        String defaultHeaderRId = null;
        String firstHeaderRId = null;
    }

    private static final class SlideRenderResult {
        final String bodyHtml;
        final String bgColorHex;

        SlideRenderResult(String bodyHtml, String bgColorHex) {
            this.bodyHtml = bodyHtml;
            this.bgColorHex = bgColorHex;
        }
    }

    private static final class CellCtx {
        final StringBuilder html = new StringBuilder();
        int colSpan = 1;
        String bgColor;
        String vAlign;
        String widthCss;
        boolean suppressBorders;
    }

    private static final class ParaCtx {
        final StringBuilder html = new StringBuilder();
        final StringBuilder plain = new StringBuilder();
        boolean hasPageBreak = false;
        boolean pageBreakBefore = false;
        boolean isBullet = false;
        String numId = null;
        int listLevel = 0;
        String styleId = "";
        String align = "";
        String shading = null;
        String bottomBorder = null;
        float spaceBefore = -1f;
        float spaceAfter = -1f;
        float lineHeight = 0f;
        float indentLeftPt = 0f;
        float firstLinePt = 0f;
        boolean bold = false;
        boolean italic = false;
        boolean underline = false;
        String color = null;
        float sizePt = 0f;
        String font = null;
    }

    private OfficeParserHelper() {
    }

    public static OfficeRenderResult renderDocx(ContentResolver resolver, Uri uri) throws Exception {
        ensureZipArchive(resolver, uri, ".doc", ".docx");
        Map<String, byte[]> entries = readZipEntriesPrefix(resolver, uri, "word/");
        byte[] docXml = entries.get("word/document.xml");
        if (docXml == null) {
            throw new IOException("Invalid DOCX document");
        }

        Map<String, String> rels = new HashMap<>();
        byte[] relsXml = entries.get("word/_rels/document.xml.rels");
        if (relsXml != null) {
            rels = parseRelationships(new ByteArrayInputStream(relsXml), "word/");
        }

        Map<String, DocxStyle> styles = new HashMap<>();
        DocxStyle docDefaults = new DocxStyle();
        docDefaults.sizePt = 11f;
        docDefaults.spaceAfterPt = 6f;
        docDefaults.lineHeight = 1.25f;
        byte[] stylesXml = entries.get("word/styles.xml");
        if (stylesXml != null) {
            parseDocxStyles(new ByteArrayInputStream(stylesXml), docDefaults, styles);
        }

        Map<String, String> numFmtByNumId = new HashMap<>();
        byte[] numberingXml = entries.get("word/numbering.xml");
        if (numberingXml != null) {
            numFmtByNumId = parseDocxNumbering(new ByteArrayInputStream(numberingXml));
        }

        PageLayoutMeta pageMeta = parseDocxPageMeta(new ByteArrayInputStream(docXml));

        // Resolve ONLY headers explicitly referenced in <w:sectPr> (prevents repeating first-page or orphan headers)
        String firstHeaderHtml = renderReferencedHeader(
                pageMeta.titlePg ? pageMeta.firstHeaderRId : pageMeta.defaultHeaderRId,
                rels, entries, docDefaults, styles, numFmtByNumId
        );
        String defaultHeaderHtml = renderReferencedHeader(
                pageMeta.defaultHeaderRId,
                rels, entries, docDefaults, styles, numFmtByNumId
        );
        if (firstHeaderHtml.isEmpty() && !pageMeta.titlePg) {
            firstHeaderHtml = defaultHeaderHtml;
        }
        // Fallback only if no headerReference tags exist in sectPr at all: show header1 on Page 1 only
        if (pageMeta.defaultHeaderRId == null && pageMeta.firstHeaderRId == null) {
            byte[] hdrXml = entries.get("word/header1.xml");
            if (hdrXml != null) {
                Map<String, String> hdrRels = new HashMap<>();
                byte[] hdrRelsXml = entries.get("word/_rels/header1.xml.rels");
                if (hdrRelsXml != null) {
                    hdrRels = parseRelationships(new ByteArrayInputStream(hdrRelsXml), "word/");
                }
                StringBuilder ignored = new StringBuilder();
                String parsedHdr = buildDocxBodyHtml(
                        new ByteArrayInputStream(hdrXml), hdrRels, entries, docDefaults, styles, numFmtByNumId, ignored, true
                );
                if (!parsedHdr.trim().isEmpty()) {
                    firstHeaderHtml = "<div class='doc-header'>" + parsedHdr + "</div>";
                }
            }
        }

        StringBuilder plainOut = new StringBuilder();
        String bodyHtml = buildDocxBodyHtml(
                new ByteArrayInputStream(docXml), rels, entries, docDefaults, styles, numFmtByNumId, plainOut, false
        );

        int vpWidth = pageMeta.pageWidthPx + 28;
        String css = "<style>"
                + "*{box-sizing:border-box;}"
                + "body{margin:0;padding:18px 12px;background:#CBD5E1;font-family:'Segoe UI',Roboto,Arial,sans-serif;color:#0F172A;}"
                + ".page{width:" + pageMeta.pageWidthPx + "px;min-height:" + pageMeta.pageHeightPx + "px;margin:0 auto 20px;background:#FFFFFF;"
                + "padding:" + pageMeta.padTopPx + "px " + pageMeta.padRightPx + "px 22px " + pageMeta.padLeftPx + "px;"
                + "border-radius:4px;box-shadow:0 3px 16px rgba(15,23,42,0.20);display:flex;flex-direction:column;"
                + "word-wrap:break-word;overflow-wrap:break-word;position:relative;}"
                + ".page-body{flex:1;overflow:hidden;}"
                + ".page-footer{margin-top:12px;padding-top:8px;border-top:1px solid #E2E8F0;text-align:center;"
                + "font-size:11px;font-weight:600;color:#64748B;height:26px;flex-shrink:0;}"
                + ".doc-header{margin-bottom:12px;padding-bottom:8px;border-bottom:1px solid #E2E8F0;flex-shrink:0;}"
                + ".doc-pb{display:none;}"
                + "h1,h2,h3,p{margin:0 0 6pt 0;}"
                + "h1{font-size:20pt;font-weight:700;color:#0F172A;line-height:1.2;}"
                + "h2{font-size:15pt;font-weight:700;color:#1E293B;line-height:1.25;}"
                + "h3{font-size:12.5pt;font-weight:700;color:#334155;line-height:1.25;}"
                + "table{width:100%;border-collapse:collapse;margin:8pt 0;table-layout:fixed;}"
                + "table.bordered td{border:1px solid #CBD5E1;padding:5px 8px;}"
                + "table.borderless td{border:none;padding:3px 6px;}"
                + "td{vertical-align:top;word-wrap:break-word;overflow-wrap:break-word;}"
                + "img{max-width:100%;height:auto;}"
                + "img.img-inline{display:inline-block;vertical-align:middle;margin:1px 2px;}"
                + "img.img-block{display:block;margin:6px auto;}"
                + "@media print{body{background:#fff;padding:0;}.page{box-shadow:none;margin:0;width:100%;min-height:auto;page-break-after:always;}.page:last-child{page-break-after:auto;}}"
                + "</style>";

        String safeFirstHdr = escapeJsTemplate(firstHeaderHtml);
        String safeDefHdr = escapeJsTemplate(defaultHeaderHtml);
        String paginatorJs = "<script>(function(){"
                + "function getDirectRows(tbl){"
                + "var out=[];for(var k=0;k<tbl.children.length;k++){"
                + "var ch=tbl.children[k];"
                + "if(ch.tagName==='TR'){out.push(ch);}"
                + "else if(ch.tagName==='TBODY'||ch.tagName==='THEAD'){"
                + "for(var m=0;m<ch.children.length;m++){if(ch.children[m].tagName==='TR')out.push(ch.children[m]);}"
                + "}}return out;}"
                + "function paginate(){"
                + "try{"
                + "var raw=document.getElementById('raw-doc');if(!raw)return;"
                + "var nodes=Array.prototype.slice.call(raw.children);"
                + "if(!nodes.length)return;"
                + "var pageH=" + pageMeta.pageHeightPx + ";"
                + "var padT=" + pageMeta.padTopPx + ";"
                + "var padB=22;var footerH=38;"
                + "var firstHdr=`" + safeFirstHdr + "`;"
                + "var defHdr=`" + safeDefHdr + "`;"
                + "var host=document.getElementById('pages-host');"
                + "var pages=[];"
                + "function newPage(){"
                + "var idx=pages.length;"
                + "var hdr=(idx===0)?firstHdr:defHdr;"
                + "var pg=document.createElement('div');pg.className='page';"
                + "if(hdr){var hd=document.createElement('div');hd.innerHTML=hdr;pg.appendChild(hd);}"
                + "var bd=document.createElement('div');bd.className='page-body';pg.appendChild(bd);"
                + "var ft=document.createElement('div');ft.className='page-footer';pg.appendChild(ft);"
                + "host.appendChild(pg);pages.push({pg:pg,bd:bd,ft:ft});"
                + "var hdrEl=pg.querySelector('.doc-header');var hdrH=hdrEl?hdrEl.offsetHeight+12:0;"
                + "var maxH=Math.max(240,pageH-padT-padB-footerH-hdrH);"
                + "return {bd:bd,maxH:maxH};"
                + "}"
                + "var cur=newPage();"
                + "function fits(){return cur.bd.scrollHeight<=cur.maxH;}"
                + "function splitTable(tbl){"
                + "var rows=getDirectRows(tbl);"
                + "var cg=null;for(var c=0;c<tbl.children.length;c++){if(tbl.children[c].tagName==='COLGROUP'){cg=tbl.children[c];break;}}"
                + "var cgHtml=cg?cg.outerHTML:'';"
                + "var makeTbl=function(){var t=document.createElement('table');t.className=tbl.className;t.innerHTML=cgHtml+'<tbody></tbody>';return t;};"
                + "var activeTbl=makeTbl();cur.bd.appendChild(activeTbl);"
                + "var activeBody=activeTbl.querySelector('tbody');"
                + "for(var r=0;r<rows.length;r++){"
                + "activeBody.appendChild(rows[r]);"
                + "if(!fits()&&activeBody.children.length>1){"
                + "activeBody.removeChild(rows[r]);"
                + "cur=newPage();activeTbl=makeTbl();cur.bd.appendChild(activeTbl);"
                + "activeBody=activeTbl.querySelector('tbody');activeBody.appendChild(rows[r]);"
                + "}"
                + "}"
                + "}"
                + "for(var i=0;i<nodes.length;i++){"
                + "var el=nodes[i];"
                + "if(el.classList&&el.classList.contains('doc-pb')){"
                + "if(cur.bd.children.length>0&&i<nodes.length-1){cur=newPage();}continue;"
                + "}"
                + "cur.bd.appendChild(el);"
                + "if(!fits()){"
                + "if(el.tagName==='TABLE'&&getDirectRows(el).length>1){"
                + "cur.bd.removeChild(el);splitTable(el);"
                + "}else if(cur.bd.children.length>1){"
                + "cur.bd.removeChild(el);cur=newPage();cur.bd.appendChild(el);"
                + "}"
                + "}"
                + "}"
                + "while(pages.length>1&&pages[pages.length-1].bd.children.length===0){"
                + "var empty=pages.pop();host.removeChild(empty.pg);"
                + "}"
                + "raw.innerHTML='';raw.style.display='none';"
                + "var total=pages.length;"
                + "for(var p=0;p<total;p++){pages[p].ft.textContent='Page '+(p+1)+' of '+total;}"
                + "}catch(e){}"
                + "}"
                + "if(document.readyState==='complete'){paginate();}else{window.addEventListener('load',paginate);}"
                + "})();</script>";

        String fullHtml = wrapHtmlDocument("width=" + vpWidth + ",minimum-scale=0.25,maximum-scale=4.0,user-scalable=yes",
                css,
                "<div id='pages-host'></div>"
                        + "<div id='raw-doc' class='page'>" + bodyHtml + "</div>"
                        + paginatorJs);
        return new OfficeRenderResult(fullHtml, plainOut.toString().trim(), 0, Collections.emptyList(), Collections.emptyList());
    }

    public static OfficeRenderResult renderSpreadsheet(
            ContentResolver resolver,
            Uri uri,
            String fileName,
            boolean isCsvOrTsv
    ) throws Exception {
        byte[] rawBytes;
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) {
                throw new IOException("Cannot open spreadsheet");
            }
            rawBytes = readBytesCapped(in, 25 * 1024 * 1024);
        }
        if (rawBytes.length == 0) {
            SpreadsheetHelper.ParsedSheet empty = new SpreadsheetHelper.ParsedSheet(
                    stripExtension(fileName, "Sheet 1"),
                    Collections.emptyList(),
                    Collections.emptyMap(),
                    false
            );
            return buildSpreadsheetRenderResult(Collections.singletonList(empty));
        }

        // 1. Real XLSX / XLSM / ZIP container (including .xlsx saved with .xls extension)
        if (rawBytes.length >= 2 && rawBytes[0] == 0x50 && rawBytes[1] == 0x4B) {
            return renderXlsxBytes(rawBytes);
        }

        // 2. Real Excel 97-2003 binary .xls (OLE2 CFB / BIFF8 / BIFF5)
        if (XlsBiffParser.isOle2Header(rawBytes)) {
            List<SpreadsheetHelper.ParsedSheet> sheets = XlsBiffParser.parse(rawBytes);
            if (sheets.isEmpty()) {
                throw new IOException("No worksheets found in .xls");
            }
            return buildSpreadsheetRenderResult(sheets);
        }

        // 3. Text-based spreadsheets: Excel 2003 XML, HTML tables saved as .xls, CSV, or TSV
        String decoded = decodeTextWithBom(rawBytes);
        String head = decoded.length() > 4096 ? decoded.substring(0, 4096) : decoded;
        String lowerName = fileName != null ? fileName.toLowerCase(Locale.US) : "";

        if (SpreadsheetHelper.looksLikeSpreadsheetXml(head)) {
            List<SpreadsheetHelper.ParsedSheet> sheets = SpreadsheetHelper.parseSpreadsheetMlXml(rawBytes);
            if (!sheets.isEmpty()) {
                return buildSpreadsheetRenderResult(sheets);
            }
        }
        if (!isCsvOrTsv && SpreadsheetHelper.looksLikeHtmlTable(decoded)) {
            List<SpreadsheetHelper.ParsedSheet> sheets = SpreadsheetHelper.parseHtmlTablesAsSheets(decoded);
            if (!sheets.isEmpty()) {
                return buildSpreadsheetRenderResult(sheets);
            }
        }

        char forcedDelimiter = lowerName.endsWith(".tsv") ? '\t' : 0;
        String sheetTitle = stripExtension(fileName, lowerName.endsWith(".tsv") ? "TSV Data" : "CSV Data");
        SpreadsheetHelper.ParsedSheet sheet = SpreadsheetHelper.parseDelimitedText(decoded, forcedDelimiter, sheetTitle);
        return buildSpreadsheetRenderResult(Collections.singletonList(sheet));
    }

    public static OfficeRenderResult renderXlsx(ContentResolver resolver, Uri uri) throws Exception {
        return renderSpreadsheet(resolver, uri, null, false);
    }

    private static OfficeRenderResult renderXlsxBytes(byte[] rawBytes) throws Exception {
        Map<String, byte[]> entries = readZipEntriesPrefixFromBytes(rawBytes, "xl/");
        List<String> sharedStrings = new ArrayList<>();
        byte[] ssXml = entries.get("xl/sharedstrings.xml");
        if (ssXml != null) {
            sharedStrings = extractSharedStrings(new ByteArrayInputStream(ssXml));
        }

        List<String> sheetNames = new ArrayList<>();
        byte[] wbXml = entries.get("xl/workbook.xml");
        if (wbXml != null) {
            sheetNames = extractWorkbookSheetNames(new ByteArrayInputStream(wbXml));
        }

        List<String> sheetPaths = new ArrayList<>();
        for (String name : entries.keySet()) {
            if (name.startsWith("xl/worksheets/sheet") && name.endsWith(".xml")) {
                sheetPaths.add(name);
            }
        }
        if (sheetPaths.isEmpty()) {
            throw new IOException("No worksheets found in XLSX");
        }
        Collections.sort(sheetPaths, (a, b) -> Integer.compare(extractFirstInt(a), extractFirstInt(b)));

        List<String> finalNames = new ArrayList<>();
        List<String> sheetHtmls = new ArrayList<>();
        StringBuilder plainOut = new StringBuilder();

        for (int i = 0; i < sheetPaths.size(); i++) {
            String label = (i < sheetNames.size() && !sheetNames.get(i).isEmpty())
                    ? sheetNames.get(i)
                    : ("Sheet " + (i + 1));
            finalNames.add(label);

            byte[] sheetXml = entries.get(sheetPaths.get(i));
            StringBuilder sheetPlain = new StringBuilder();
            String tableHtml = (sheetXml != null)
                    ? buildWorksheetHtml(new ByteArrayInputStream(sheetXml), sharedStrings, sheetPlain)
                    : "<p style='padding:16px;color:#64748B;'>Empty sheet</p>";

            if (i > 0) {
                plainOut.append("\n\n");
            }
            plainOut.append(label).append("\n").append(sheetPlain);
            sheetHtmls.add(wrapSpreadsheetSheetHtml(tableHtml, false));
        }

        return new OfficeRenderResult(sheetHtmls.get(0), plainOut.toString().trim(), sheetHtmls.size(), finalNames, sheetHtmls);
    }

    private static OfficeRenderResult buildSpreadsheetRenderResult(List<SpreadsheetHelper.ParsedSheet> sheets) {
        List<String> names = new ArrayList<>();
        List<String> htmls = new ArrayList<>();
        StringBuilder plainOut = new StringBuilder();

        for (int i = 0; i < sheets.size(); i++) {
            SpreadsheetHelper.ParsedSheet sheet = sheets.get(i);
            names.add(sheet.name);
            StringBuilder sheetPlain = new StringBuilder();
            String tableHtml = buildGridTableHtml(sheet.rows, sheet.colWidths, sheetPlain);
            if (i > 0) {
                plainOut.append("\n\n");
            }
            plainOut.append(sheet.name).append("\n").append(sheetPlain);
            htmls.add(wrapSpreadsheetSheetHtml(tableHtml, sheet.truncated));
        }

        if (htmls.isEmpty()) {
            htmls.add(wrapSpreadsheetSheetHtml("<p style='padding:16px;color:#64748B;'>Empty spreadsheet</p>", false));
            names.add("Sheet 1");
        }

        return new OfficeRenderResult(htmls.get(0), plainOut.toString().trim(), htmls.size(), names, htmls);
    }

    private static String wrapSpreadsheetSheetHtml(String tableHtml, boolean truncated) {
        String css = "<style>"
                + "body{margin:0;padding:8px;background:#F8FAFC;font-family:'Segoe UI',Roboto,Arial,sans-serif;color:#0F172A;}"
                + ".grid-wrap{overflow:auto;max-height:calc(100vh - 16px);background:#FFFFFF;border:1px solid #CBD5E1;border-radius:8px;}"
                + "table{border-collapse:collapse;font-size:13px;min-width:100%;}"
                + "th,td{border:1px solid #E2E8F0;padding:7px 10px;white-space:nowrap;max-width:320px;overflow:hidden;text-overflow:ellipsis;}"
                + "thead th{background:#F1F5F9;color:#475569;font-weight:700;text-align:center;position:sticky;top:0;z-index:2;}"
                + "thead th.row-hdr{left:0;z-index:3;}"
                + ".row-hdr{background:#F1F5F9;color:#475569;font-weight:600;text-align:center;position:sticky;left:0;z-index:1;min-width:38px;}"
                + "tr.hdr-row td{background:#FEF2F2;font-weight:700;color:#0F172A;}"
                + "tr:nth-child(even) td{background:#F8FAFC;}"
                + ".num{text-align:right;font-variant-numeric:tabular-nums;}"
                + ".trunc-note{margin-top:8px;padding:8px 12px;background:#FEF3C7;color:#92400E;border-radius:6px;font-size:12px;}"
                + "</style>";
        String note = truncated
                ? "<div class='trunc-note'>Showing first " + SpreadsheetHelper.MAX_ROWS + " rows for smooth performance.</div>"
                : "";
        return wrapHtmlDocument("width=device-width,initial-scale=1.0,maximum-scale=4.0,user-scalable=yes",
                css, "<div class='grid-wrap'>" + tableHtml + "</div>" + note);
    }

    private static String buildGridTableHtml(
            List<List<String>> rows,
            Map<Integer, Float> colWidths,
            StringBuilder plainOut
    ) {
        if (rows == null || rows.isEmpty()) {
            return "<p style='padding:16px;color:#64748B;'>Empty worksheet</p>";
        }
        int maxCols = 0;
        for (List<String> row : rows) {
            if (row != null) {
                maxCols = Math.max(maxCols, row.size());
                if (!row.isEmpty()) {
                    plainOut.append(String.join(" | ", row)).append("\n");
                }
            }
        }
        if (maxCols == 0) {
            return "<p style='padding:16px;color:#64748B;'>Empty worksheet</p>";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("<table>");
        if (colWidths != null && !colWidths.isEmpty()) {
            sb.append("<colgroup><col style='width:38px;'/>");
            for (int c = 0; c < maxCols; c++) {
                Float w = colWidths.get(c);
                sb.append(w != null ? ("<col style='min-width:" + Math.round(w) + "px;'/>") : "<col/>");
            }
            sb.append("</colgroup>");
        }
        sb.append("<thead><tr><th class='row-hdr'>#</th>");
        for (int c = 0; c < maxCols; c++) {
            sb.append("<th>").append(indexToColName(c)).append("</th>");
        }
        sb.append("</tr></thead><tbody>");

        for (int r = 0; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            sb.append(r == 0 ? "<tr class='hdr-row'>" : "<tr>");
            sb.append("<th class='row-hdr'>").append(r + 1).append("</th>");
            for (int c = 0; c < maxCols; c++) {
                String val = (row != null && c < row.size()) ? row.get(c) : "";
                boolean numeric = isNumeric(val);
                sb.append(numeric ? "<td class='num'>" : "<td>")
                        .append(escapeHtml(val))
                        .append("</td>");
            }
            sb.append("</tr>");
        }
        sb.append("</tbody></table>");
        return sb.toString();
    }

    private static String decodeTextWithBom(byte[] bytes) {
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE) {
            return new String(bytes, 2, bytes.length - 2, java.nio.charset.StandardCharsets.UTF_16LE);
        }
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF) {
            return new String(bytes, 2, bytes.length - 2, java.nio.charset.StandardCharsets.UTF_16BE);
        }
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            return new String(bytes, 3, bytes.length - 3, java.nio.charset.StandardCharsets.UTF_8);
        }
        return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static String stripExtension(String fileName, String fallback) {
        if (fileName == null || fileName.trim().isEmpty()) {
            return fallback;
        }
        String trimmed = fileName.trim();
        int dot = trimmed.lastIndexOf('.');
        String base = dot > 0 ? trimmed.substring(0, dot) : trimmed;
        if (base.length() > 28) {
            base = base.substring(0, 28);
        }
        return base.isEmpty() ? fallback : base;
    }

    private static byte[] readBytesCapped(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        int read;
        while ((read = in.read(buf)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new IOException("Spreadsheet file is too large");
            }
            baos.write(buf, 0, read);
        }
        return baos.toByteArray();
    }

    private static Map<String, byte[]> readZipEntriesPrefixFromBytes(byte[] rawBytes, String prefix)
            throws IOException {
        Map<String, byte[]> map = new HashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(rawBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (name != null) {
                    String clean = name.startsWith("/") ? name.substring(1) : name;
                    String lower = clean.toLowerCase(Locale.US);
                    if (lower.startsWith(prefix)) {
                        map.put(lower, readLimitedBytes(zis));
                    }
                }
            }
        }
        return map;
    }

    public static OfficeRenderResult renderPptx(ContentResolver resolver, Uri uri) throws Exception {
        ensureZipArchive(resolver, uri, ".ppt", ".pptx");
        Map<String, byte[]> entries = readZipEntriesPrefix(resolver, uri, "ppt/");
        List<String> slides = new ArrayList<>();
        for (String name : entries.keySet()) {
            if (name.startsWith("ppt/slides/slide") && name.endsWith(".xml")) {
                slides.add(name);
            }
        }
        if (slides.isEmpty()) {
            throw new IOException("No slides found in PPTX");
        }
        Collections.sort(slides, (a, b) -> Integer.compare(extractFirstInt(a), extractFirstInt(b)));

        StringBuilder htmlCards = new StringBuilder();
        StringBuilder plainOut = new StringBuilder();

        for (int i = 0; i < slides.size(); i++) {
            String slidePath = slides.get(i);
            String slideFile = slidePath.substring(slidePath.lastIndexOf('/') + 1);
            String relsPath = "ppt/slides/_rels/" + slideFile + ".rels";
            Map<String, String> rels = new HashMap<>();
            if (entries.containsKey(relsPath)) {
                rels = parseRelationships(new ByteArrayInputStream(entries.get(relsPath)), "ppt/slides/");
            }

            StringBuilder slidePlain = new StringBuilder();
            byte[] slideXml = entries.get(slidePath);
            SlideRenderResult slideRes = (slideXml != null)
                    ? buildPptxSlideHtml(new ByteArrayInputStream(slideXml), rels, entries, slidePlain)
                    : new SlideRenderResult("", null);

            if (i > 0) {
                plainOut.append("\n\n");
            }
            plainOut.append("Slide ").append(i + 1).append("\n").append(slidePlain);

            String bgStyle = (slideRes.bgColorHex != null) ? (" style='background:#" + slideRes.bgColorHex + ";'") : "";
            htmlCards.append("<div class='slide'>")
                    .append("<div class='slide-bar'>Slide ").append(i + 1).append(" / ").append(slides.size()).append("</div>")
                    .append("<div class='slide-body'").append(bgStyle).append(">")
                    .append(slideRes.bodyHtml.isEmpty() ? "<p style='color:#94A3B8'>(Visual / empty slide)</p>" : slideRes.bodyHtml)
                    .append("</div></div>");
        }

        String css = "<style>"
                + "*{box-sizing:border-box;}"
                + "body{margin:0;padding:16px 12px;background:#CBD5E1;font-family:'Segoe UI',Roboto,Arial,sans-serif;color:#0F172A;}"
                + ".slide{width:920px;margin:0 auto 20px;background:#FFFFFF;border-radius:10px;overflow:hidden;box-shadow:0 4px 16px rgba(15,23,42,0.18);border-top:6px solid #EA580C;}"
                + ".slide-bar{background:#FFF7ED;color:#9A3412;font-size:14px;font-weight:700;padding:9px 22px;border-bottom:1px solid #FFEDD5;}"
                + ".slide-body{padding:28px 36px;min-height:460px;line-height:1.45;}"
                + ".slide-title{font-size:28px;font-weight:700;color:#0F172A;margin:0 0 16px;}"
                + "p{margin:7px 0;font-size:17px;}"
                + "table{width:100%;border-collapse:collapse;margin:14px 0;font-size:14px;}"
                + "td,th{border:1px solid #CBD5E1;padding:8px 10px;}"
                + "img{max-width:100%;height:auto;border-radius:6px;margin:10px auto;display:block;}"
                + "@media print{.slide{page-break-inside:avoid;width:100%;box-shadow:none;}}"
                + "</style>";

        String fullHtml = wrapHtmlDocument("width=948,minimum-scale=0.25,maximum-scale=4.0,user-scalable=yes",
                css, htmlCards.toString());
        return new OfficeRenderResult(fullHtml, plainOut.toString().trim(), slides.size(), Collections.emptyList(), Collections.emptyList());
    }

    public static String extractDocxText(InputStream xmlStream) throws Exception {
        StringBuilder plainOut = new StringBuilder();
        buildDocxBodyHtml(xmlStream, Collections.emptyMap(), Collections.emptyMap(),
                new DocxStyle(), Collections.emptyMap(), Collections.emptyMap(), plainOut, false);
        return plainOut.toString().trim();
    }

    private static PageLayoutMeta parseDocxPageMeta(InputStream xmlStream) {
        PageLayoutMeta meta = new PageLayoutMeta();
        try {
            XmlPullParser parser = Xml.newPullParser();
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
            parser.setInput(xmlStream, "UTF-8");
            int event = parser.getEventType();
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    String local = localTagName(parser.getName());
                    if ("pgSz".equals(local)) {
                        String wAttr = findAttrByLocal(parser, "w");
                        String hAttr = findAttrByLocal(parser, "h");
                        String orient = findAttrByLocal(parser, "orient");
                        if ("landscape".equalsIgnoreCase(orient)) {
                            meta.pageWidthPx = 1123;
                            meta.pageHeightPx = 794;
                        } else {
                            if (wAttr != null) {
                                int px = Math.round(Integer.parseInt(wAttr) / 15f);
                                meta.pageWidthPx = Math.max(720, Math.min(1200, px));
                            }
                            if (hAttr != null) {
                                int hpx = Math.round(Integer.parseInt(hAttr) / 15f);
                                meta.pageHeightPx = Math.max(780, Math.min(1400, hpx));
                            } else {
                                meta.pageHeightPx = Math.round(meta.pageWidthPx * 1.414f);
                            }
                        }
                    } else if ("pgMar".equals(local)) {
                        meta.padTopPx = twipsToPadPx(findAttrByLocal(parser, "top"), 48);
                        meta.padRightPx = twipsToPadPx(findAttrByLocal(parser, "right"), 54);
                        meta.padBottomPx = twipsToPadPx(findAttrByLocal(parser, "bottom"), 48);
                        meta.padLeftPx = twipsToPadPx(findAttrByLocal(parser, "left"), 54);
                    } else if ("titlePg".equals(local)) {
                        String v = findAttrByLocal(parser, "val");
                        meta.titlePg = !"0".equals(v) && !"false".equalsIgnoreCase(v);
                    } else if ("headerReference".equals(local)) {
                        String type = findAttrByLocal(parser, "type");
                        String rId = findAttrByLocal(parser, "id");
                        if (rId != null) {
                            if ("first".equalsIgnoreCase(type)) {
                                meta.firstHeaderRId = rId;
                            } else if ("default".equalsIgnoreCase(type) && meta.defaultHeaderRId == null) {
                                meta.defaultHeaderRId = rId;
                            }
                        }
                    }
                }
                event = parser.next();
            }
        } catch (Exception ignored) {
        }
        return meta;
    }

    private static String renderReferencedHeader(
            String rId,
            Map<String, String> rels,
            Map<String, byte[]> entries,
            DocxStyle defaults,
            Map<String, DocxStyle> styles,
            Map<String, String> numFmtByNumId
    ) {
        if (rId == null || !rels.containsKey(rId)) {
            return "";
        }
        String hdrPath = rels.get(rId).toLowerCase(Locale.US);
        byte[] hdrXml = entries.get(hdrPath);
        if (hdrXml == null) {
            return "";
        }
        try {
            String fileName = hdrPath.substring(hdrPath.lastIndexOf('/') + 1);
            Map<String, String> hdrRels = new HashMap<>();
            byte[] hdrRelsXml = entries.get("word/_rels/" + fileName + ".rels");
            if (hdrRelsXml != null) {
                hdrRels = parseRelationships(new ByteArrayInputStream(hdrRelsXml), "word/");
            }
            StringBuilder ignored = new StringBuilder();
            String parsedHdr = buildDocxBodyHtml(
                    new ByteArrayInputStream(hdrXml), hdrRels, entries, defaults, styles, numFmtByNumId, ignored, true
            );
            return parsedHdr.trim().isEmpty() ? "" : ("<div class='doc-header'>" + parsedHdr + "</div>");
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String escapeJsTemplate(String s) {
        if (s == null || s.isEmpty()) return "";
        return s.replace("\\", "\\\\").replace("`", "\\`").replace("${", "\\${");
    }

    private static int twipsToPadPx(String val, int fallback) {
        if (val == null) return fallback;
        try {
            int px = Math.round(Integer.parseInt(val) / 15f);
            return Math.max(20, Math.min(96, px));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static Map<String, String> parseDocxNumbering(InputStream xmlStream) {
        Map<String, String> abstractFmt = new HashMap<>();
        Map<String, String> numToAbstract = new HashMap<>();
        try {
            XmlPullParser parser = Xml.newPullParser();
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
            parser.setInput(xmlStream, "UTF-8");
            String curAbstractId = null;
            String curNumId = null;
            int event = parser.getEventType();
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    String local = localTagName(parser.getName());
                    if ("abstractNum".equals(local)) {
                        curAbstractId = findAttrByLocal(parser, "abstractNumId");
                    } else if ("numFmt".equals(local) && curAbstractId != null && !abstractFmt.containsKey(curAbstractId)) {
                        String val = findAttrByLocal(parser, "val");
                        if (val != null) abstractFmt.put(curAbstractId, val.toLowerCase(Locale.US));
                    } else if ("num".equals(local)) {
                        curNumId = findAttrByLocal(parser, "numId");
                    } else if ("abstractNumId".equals(local) && curNumId != null) {
                        String ref = findAttrByLocal(parser, "val");
                        if (ref != null) numToAbstract.put(curNumId, ref);
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    String local = localTagName(parser.getName());
                    if ("abstractNum".equals(local)) curAbstractId = null;
                    else if ("num".equals(local)) curNumId = null;
                }
                event = parser.next();
            }
        } catch (Exception ignored) {
        }
        Map<String, String> result = new HashMap<>();
        for (Map.Entry<String, String> e : numToAbstract.entrySet()) {
            String fmt = abstractFmt.get(e.getValue());
            if (fmt != null) result.put(e.getKey(), fmt);
        }
        return result;
    }

    private static void ensureZipArchive(ContentResolver resolver, Uri uri, String legacyExt, String modernExt)
            throws IOException {
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) {
                throw new IOException("Cannot open file");
            }
            byte[] header = new byte[4];
            int n = in.read(header);
            if (n < 2 || header[0] != 0x50 || header[1] != 0x4B) {
                throw new LegacyFormatException("Legacy binary " + legacyExt + " format requires conversion to " + modernExt + " or PDF.");
            }
        }
    }

    private static void parseDocxStyles(InputStream xmlStream, DocxStyle defaults, Map<String, DocxStyle> styles) {
        try {
            XmlPullParser parser = Xml.newPullParser();
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
            parser.setInput(xmlStream, "UTF-8");

            boolean inDocDefaults = false;
            boolean inStyle = false;
            DocxStyle active = null;
            String activeId = null;

            int event = parser.getEventType();
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    String local = localTagName(parser.getName());
                    if ("docDefaults".equals(local)) {
                        inDocDefaults = true;
                        active = defaults;
                    } else if ("style".equals(local)) {
                        inStyle = true;
                        activeId = findAttrByLocal(parser, "styleId");
                        active = new DocxStyle();
                    } else if (active != null) {
                        if ("b".equals(local)) {
                            String v = findAttrByLocal(parser, "val");
                            active.bold = !"0".equals(v) && !"false".equalsIgnoreCase(v);
                        } else if ("i".equals(local)) {
                            String v = findAttrByLocal(parser, "val");
                            active.italic = !"0".equals(v) && !"false".equalsIgnoreCase(v);
                        } else if ("u".equals(local)) {
                            String v = findAttrByLocal(parser, "val");
                            active.underline = !"none".equalsIgnoreCase(v);
                        } else if ("color".equals(local)) {
                            String v = findAttrByLocal(parser, "val");
                            if (isValidHexColor(v)) active.color = v;
                        } else if ("sz".equals(local)) {
                            try {
                                active.sizePt = Integer.parseInt(findAttrByLocal(parser, "val")) / 2f;
                            } catch (Exception ignored) {
                            }
                        } else if ("jc".equals(local)) {
                            String v = findAttrByLocal(parser, "val");
                            if ("center".equals(v) || "right".equals(v) || "both".equals(v)) {
                                active.align = "both".equals(v) ? "justify" : v;
                            }
                        } else if ("rFonts".equals(local)) {
                            String f = findAttrByLocal(parser, "ascii");
                            if (f != null && !f.isEmpty()) active.fontFamily = mapFontFamily(f);
                        } else if ("spacing".equals(local)) {
                            try {
                                String before = findAttrByLocal(parser, "before");
                                if (before != null) active.spaceBeforePt = Integer.parseInt(before) / 20f;
                                String after = findAttrByLocal(parser, "after");
                                if (after != null) active.spaceAfterPt = Integer.parseInt(after) / 20f;
                                String line = findAttrByLocal(parser, "line");
                                if (line != null) active.lineHeight = Math.max(1.0f, Math.min(2.2f, Integer.parseInt(line) / 240f));
                            } catch (Exception ignored) {
                            }
                        }
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    String local = localTagName(parser.getName());
                    if ("docDefaults".equals(local)) {
                        inDocDefaults = false;
                        active = null;
                    } else if ("style".equals(local) && inStyle) {
                        if (activeId != null && active != null) {
                            styles.put(activeId.toLowerCase(Locale.US), active);
                        }
                        inStyle = false;
                        active = inDocDefaults ? defaults : null;
                        activeId = null;
                    }
                }
                event = parser.next();
            }
        } catch (Exception ignored) {
        }
    }

    private static String buildDocxBodyHtml(
            InputStream xmlStream,
            Map<String, String> rels,
            Map<String, byte[]> entries,
            DocxStyle defaults,
            Map<String, DocxStyle> styles,
            Map<String, String> numFmtByNumId,
            StringBuilder plainOut,
            boolean isHeader
    ) throws Exception {
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        parser.setInput(xmlStream, "UTF-8");

        StringBuilder rootHtml = new StringBuilder();
        Deque<TableCtx> tableStack = new ArrayDeque<>();
        Deque<CellCtx> cellStack = new ArrayDeque<>();
        Deque<ParaCtx> paraStack = new ArrayDeque<>();
        Map<String, Integer> listCounters = new HashMap<>();

        int fallbackDepth = 0;
        int delDepth = 0;
        boolean inPPr = false;
        boolean inRun = false;
        boolean inDrawing = false;
        boolean inAnchor = false;
        boolean inTblPr = false;
        boolean inTblBorders = false;
        boolean inTcBorders = false;
        boolean inPBdr = false;

        boolean rBold = false, rItalic = false, rUnderline = false, rStrike = false;
        String rColor = null, rHighlight = null, rFont = null;
        float rSizePt = 0f;

        int drawWidthPx = 0;
        int drawHeightPx = 0;

        int event = parser.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                String local = localTagName(parser.getName());

                if ("Fallback".equals(local)) {
                    fallbackDepth++;
                    event = parser.next();
                    continue;
                }
                if (fallbackDepth > 0) {
                    event = parser.next();
                    continue;
                }
                if ("del".equals(local)) {
                    delDepth++;
                    event = parser.next();
                    continue;
                }
                if (delDepth > 0) {
                    event = parser.next();
                    continue;
                }

                ParaCtx curP = paraStack.peek();

                if ("tbl".equals(local)) {
                    tableStack.push(new TableCtx());
                } else if ("tblPr".equals(local)) {
                    inTblPr = true;
                } else if ("tblBorders".equals(local) && inTblPr) {
                    inTblBorders = true;
                } else if ("gridCol".equals(local) && !tableStack.isEmpty()) {
                    try {
                        String w = findAttrByLocal(parser, "w");
                        if (w != null) tableStack.peek().gridCols.add(Math.max(1, Integer.parseInt(w)));
                    } catch (Exception ignored) {
                    }
                } else if ("tcBorders".equals(local)) {
                    inTcBorders = true;
                } else if (inTblBorders && !tableStack.isEmpty()
                        && ("top".equals(local) || "left".equals(local) || "bottom".equals(local)
                        || "right".equals(local) || "insideH".equals(local) || "insideV".equals(local))) {
                    String val = findAttrByLocal(parser, "val");
                    TableCtx tbl = tableStack.peek();
                    if (!tbl.explicitBordersSet) {
                        tbl.hasVisibleBorders = false;
                        tbl.explicitBordersSet = true;
                    }
                    if (val != null && !"none".equalsIgnoreCase(val) && !"nil".equalsIgnoreCase(val)) {
                        tbl.hasVisibleBorders = true;
                    }
                } else if (inTcBorders && !cellStack.isEmpty()
                        && ("top".equals(local) || "left".equals(local) || "bottom".equals(local) || "right".equals(local))) {
                    String val = findAttrByLocal(parser, "val");
                    if ("none".equalsIgnoreCase(val) || "nil".equalsIgnoreCase(val)) {
                        cellStack.peek().suppressBorders = true;
                    }
                } else if ("tr".equals(local) && !tableStack.isEmpty()) {
                    tableStack.peek().cellCountInRow = 0;
                    tableStack.peek().html.append("<tr>");
                } else if ("tc".equals(local) && !tableStack.isEmpty()) {
                    cellStack.push(new CellCtx());
                } else if ("gridSpan".equals(local) && !cellStack.isEmpty()) {
                    try {
                        cellStack.peek().colSpan = Math.max(1, Integer.parseInt(findAttrByLocal(parser, "val")));
                    } catch (Exception ignored) {
                    }
                } else if ("tcW".equals(local) && !cellStack.isEmpty()) {
                    String wVal = findAttrByLocal(parser, "w");
                    String wType = findAttrByLocal(parser, "type");
                    try {
                        int n = Integer.parseInt(wVal);
                        if ("pct".equalsIgnoreCase(wType) && n > 0) {
                            cellStack.peek().widthCss = (n / 50.0f) + "%";
                        } else if ("dxa".equalsIgnoreCase(wType) && n > 0) {
                            cellStack.peek().widthCss = Math.round(n / 15.0f) + "px";
                        }
                    } catch (Exception ignored) {
                    }
                } else if ("vAlign".equals(local) && !cellStack.isEmpty()) {
                    String v = findAttrByLocal(parser, "val");
                    if ("center".equals(v) || "bottom".equals(v)) {
                        cellStack.peek().vAlign = "center".equals(v) ? "middle" : "bottom";
                    }
                } else if ("p".equals(local)) {
                    paraStack.push(new ParaCtx());
                } else if ("pPr".equals(local)) {
                    inPPr = true;
                } else if ("pageBreakBefore".equals(local) && inPPr && curP != null) {
                    String val = findAttrByLocal(parser, "val");
                    if (!"0".equals(val) && !"false".equalsIgnoreCase(val)) {
                        curP.pageBreakBefore = true;
                    }
                } else if ("pBdr".equals(local) && inPPr) {
                    inPBdr = true;
                } else if (inPBdr && "bottom".equals(local) && curP != null) {
                    String val = findAttrByLocal(parser, "val");
                    String col = findAttrByLocal(parser, "color");
                    if (val != null && !"none".equalsIgnoreCase(val) && !"nil".equalsIgnoreCase(val)) {
                        curP.bottomBorder = isValidHexColor(col) ? ("#" + col) : "#CBD5E1";
                    }
                } else if ("pStyle".equals(local) && inPPr && curP != null) {
                    String val = findAttrByLocal(parser, "val");
                    if (val != null) {
                        curP.styleId = val.toLowerCase(Locale.US);
                        DocxStyle st = styles.get(curP.styleId);
                        if (st != null) {
                            if (st.bold != null) curP.bold = st.bold;
                            if (st.italic != null) curP.italic = st.italic;
                            if (st.underline != null) curP.underline = st.underline;
                            if (st.color != null) curP.color = st.color;
                            if (st.sizePt > 0) curP.sizePt = st.sizePt;
                            if (st.align != null) curP.align = st.align;
                            if (st.fontFamily != null) curP.font = st.fontFamily;
                            if (st.spaceBeforePt >= 0) curP.spaceBefore = st.spaceBeforePt;
                            if (st.spaceAfterPt >= 0) curP.spaceAfter = st.spaceAfterPt;
                            if (st.lineHeight > 0) curP.lineHeight = st.lineHeight;
                        }
                    }
                } else if ("jc".equals(local) && inPPr && curP != null) {
                    String val = findAttrByLocal(parser, "val");
                    if ("center".equals(val) || "right".equals(val) || "both".equals(val) || "left".equals(val)) {
                        curP.align = "both".equals(val) ? "justify" : val;
                    }
                } else if ("spacing".equals(local) && inPPr && curP != null) {
                    try {
                        String before = findAttrByLocal(parser, "before");
                        if (before != null) curP.spaceBefore = Integer.parseInt(before) / 20f;
                        String after = findAttrByLocal(parser, "after");
                        if (after != null) curP.spaceAfter = Integer.parseInt(after) / 20f;
                        String line = findAttrByLocal(parser, "line");
                        if (line != null) curP.lineHeight = Math.max(1.0f, Math.min(2.2f, Integer.parseInt(line) / 240f));
                    } catch (Exception ignored) {
                    }
                } else if ("ind".equals(local) && inPPr && curP != null) {
                    try {
                        String left = findAttrByLocal(parser, "left");
                        if (left != null) curP.indentLeftPt = Math.max(0f, Integer.parseInt(left) / 20f);
                        String first = findAttrByLocal(parser, "firstLine");
                        if (first != null) curP.firstLinePt = Integer.parseInt(first) / 20f;
                    } catch (Exception ignored) {
                    }
                } else if ("numPr".equals(local) && curP != null) {
                    curP.isBullet = true;
                } else if ("ilvl".equals(local) && curP != null && curP.isBullet) {
                    try {
                        curP.listLevel = Math.max(0, Integer.parseInt(findAttrByLocal(parser, "val")));
                    } catch (Exception ignored) {
                    }
                } else if ("numId".equals(local) && curP != null && curP.isBullet) {
                    curP.numId = findAttrByLocal(parser, "val");
                } else if ("shd".equals(local)) {
                    String fill = findAttrByLocal(parser, "fill");
                    if (isValidHexColor(fill)) {
                        if (inPPr && curP != null) {
                            curP.shading = fill;
                        } else if (!cellStack.isEmpty() && !inRun) {
                            cellStack.peek().bgColor = fill;
                        }
                    }
                } else if ("r".equals(local)) {
                    inRun = true;
                    rBold = curP != null && curP.bold;
                    rItalic = curP != null && curP.italic;
                    rUnderline = curP != null && curP.underline;
                    rStrike = false;
                    rColor = curP != null ? curP.color : null;
                    rHighlight = null;
                    rSizePt = curP != null ? curP.sizePt : 0f;
                    rFont = curP != null ? curP.font : null;
                } else if ("b".equals(local)) {
                    String v = findAttrByLocal(parser, "val");
                    boolean on = !"0".equals(v) && !"false".equalsIgnoreCase(v);
                    if (inRun) rBold = on;
                    else if (inPPr && curP != null) curP.bold = on;
                } else if ("i".equals(local)) {
                    String v = findAttrByLocal(parser, "val");
                    boolean on = !"0".equals(v) && !"false".equalsIgnoreCase(v);
                    if (inRun) rItalic = on;
                    else if (inPPr && curP != null) curP.italic = on;
                } else if ("u".equals(local)) {
                    String v = findAttrByLocal(parser, "val");
                    boolean on = !"none".equalsIgnoreCase(v);
                    if (inRun) rUnderline = on;
                    else if (inPPr && curP != null) curP.underline = on;
                } else if ("strike".equals(local) && inRun) {
                    String v = findAttrByLocal(parser, "val");
                    rStrike = !"0".equals(v) && !"false".equalsIgnoreCase(v);
                } else if ("color".equals(local)) {
                    String v = findAttrByLocal(parser, "val");
                    if (isValidHexColor(v)) {
                        if (inRun) rColor = v;
                        else if (inPPr && curP != null) curP.color = v;
                    }
                } else if ("highlight".equals(local) && inRun) {
                    rHighlight = mapHighlightColor(findAttrByLocal(parser, "val"));
                } else if ("sz".equals(local)) {
                    try {
                        float sz = Integer.parseInt(findAttrByLocal(parser, "val")) / 2f;
                        if (inRun) rSizePt = sz;
                        else if (inPPr && curP != null) curP.sizePt = sz;
                    } catch (Exception ignored) {
                    }
                } else if ("rFonts".equals(local)) {
                    String f = findAttrByLocal(parser, "ascii");
                    if (f != null && !f.isEmpty()) {
                        String mapped = mapFontFamily(f);
                        if (inRun) rFont = mapped;
                        else if (inPPr && curP != null) curP.font = mapped;
                    }
                } else if ("drawing".equals(local)) {
                    inDrawing = true;
                    inAnchor = false;
                    drawWidthPx = 0;
                    drawHeightPx = 0;
                } else if ("anchor".equals(local) && inDrawing) {
                    inAnchor = true;
                } else if (("extent".equals(local) || "ext".equals(local)) && inDrawing && drawWidthPx == 0) {
                    try {
                        String cx = findAttrByLocal(parser, "cx");
                        String cy = findAttrByLocal(parser, "cy");
                        if (cx != null) drawWidthPx = (int) Math.round(Long.parseLong(cx) / EMU_PER_CSS_PX);
                        if (cy != null) drawHeightPx = (int) Math.round(Long.parseLong(cy) / EMU_PER_CSS_PX);
                    } catch (Exception ignored) {
                    }
                } else if ("blip".equals(local) || "imagedata".equals(local)) {
                    if (curP != null) {
                        String rId = findAttrByLocal(parser, "embed");
                        if (rId == null) rId = findAttrByLocal(parser, "id");
                        if (rId == null) rId = findAttrByLocal(parser, "link");
                        String imgTag = buildEmbeddedImageHtml(rId, rels, entries, drawWidthPx, drawHeightPx, inAnchor);
                        if (!imgTag.isEmpty()) {
                            curP.html.append(imgTag);
                        }
                    }
                } else if ("t".equals(local) && curP != null) {
                    String text = parser.nextText();
                    curP.plain.append(text);
                    float effectiveSize = rSizePt > 0 ? rSizePt : (defaults.sizePt > 0 ? defaults.sizePt : 11f);
                    curP.html.append(formatStyledSpan(text, rBold, rItalic, rUnderline, rStrike, rColor, rHighlight, effectiveSize, rFont));
                } else if ("tab".equals(local) && curP != null) {
                    curP.plain.append("    ");
                    curP.html.append("&nbsp;&nbsp;&nbsp;&nbsp;");
                } else if ("br".equals(local) && curP != null) {
                    String brType = findAttrByLocal(parser, "type");
                    if ("page".equalsIgnoreCase(brType) && !isHeader && tableStack.isEmpty()) {
                        curP.hasPageBreak = true;
                    } else {
                        curP.plain.append("\n");
                        curP.html.append("<br/>");
                    }
                }
            } else if (event == XmlPullParser.END_TAG) {
                String local = localTagName(parser.getName());
                if ("Fallback".equals(local)) {
                    fallbackDepth = Math.max(0, fallbackDepth - 1);
                    event = parser.next();
                    continue;
                }
                if (fallbackDepth > 0) {
                    event = parser.next();
                    continue;
                }
                if ("del".equals(local)) {
                    delDepth = Math.max(0, delDepth - 1);
                    event = parser.next();
                    continue;
                }
                if (delDepth > 0) {
                    event = parser.next();
                    continue;
                }

                if ("drawing".equals(local)) {
                    inDrawing = false;
                    inAnchor = false;
                } else if ("r".equals(local)) {
                    inRun = false;
                    rBold = false;
                    rItalic = false;
                    rUnderline = false;
                    rStrike = false;
                    rColor = null;
                    rHighlight = null;
                    rSizePt = 0f;
                    rFont = null;
                } else if ("pBdr".equals(local)) {
                    inPBdr = false;
                } else if ("pPr".equals(local)) {
                    inPPr = false;
                } else if ("tblBorders".equals(local)) {
                    inTblBorders = false;
                } else if ("tblPr".equals(local)) {
                    inTblPr = false;
                } else if ("tcBorders".equals(local)) {
                    inTcBorders = false;
                } else if ("p".equals(local) && !paraStack.isEmpty()) {
                    ParaCtx finishedP = paraStack.pop();
                    if (finishedP.pageBreakBefore && tableStack.isEmpty() && paraStack.isEmpty() && !isHeader) {
                        rootHtml.append("<div class='doc-pb'></div>");
                    }
                    String content = finishedP.html.toString();
                    if (!content.isEmpty()) {
                        if (finishedP.isBullet) {
                            String fmt = (finishedP.numId != null) ? numFmtByNumId.get(finishedP.numId) : null;
                            if (fmt != null && !fmt.contains("bullet") && !"none".equals(fmt)) {
                                String key = finishedP.numId + "_" + finishedP.listLevel;
                                int next = listCounters.getOrDefault(key, 0) + 1;
                                listCounters.put(key, next);
                                content = "<b>" + next + ".</b>&nbsp;" + content;
                            } else {
                                content = "•&nbsp;" + content;
                            }
                        }
                        String tagName = resolveHeadingTag(finishedP.styleId);
                        StringBuilder pCss = new StringBuilder();
                        if (!finishedP.align.isEmpty()) pCss.append("text-align:").append(finishedP.align).append(";");
                        if (finishedP.spaceBefore >= 0) pCss.append("margin-top:").append(finishedP.spaceBefore).append("pt;");
                        if (finishedP.spaceAfter >= 0) pCss.append("margin-bottom:").append(finishedP.spaceAfter).append("pt;");
                        else if (!cellStack.isEmpty()) pCss.append("margin-bottom:2pt;");
                        if (finishedP.lineHeight > 0) pCss.append("line-height:").append(finishedP.lineHeight).append(";");
                        float indent = finishedP.indentLeftPt + (finishedP.isBullet ? (finishedP.listLevel + 1) * 14f : 0f);
                        if (indent > 0) pCss.append("margin-left:").append(indent).append("pt;");
                        if (finishedP.firstLinePt != 0) pCss.append("text-indent:").append(finishedP.firstLinePt).append("pt;");
                        if (finishedP.shading != null) pCss.append("background:#").append(finishedP.shading).append(";padding:4px 8px;border-radius:3px;");
                        if (finishedP.bottomBorder != null) pCss.append("border-bottom:1.5px solid ").append(finishedP.bottomBorder).append(";padding-bottom:3px;");

                        String styleAttr = pCss.length() > 0 ? (" style='" + pCss + "'") : "";
                        String block = "<" + tagName + styleAttr + ">" + content + "</" + tagName + ">";
                        appendTarget(cellStack, tableStack, rootHtml, block);
                    }
                    if (finishedP.hasPageBreak && tableStack.isEmpty() && paraStack.isEmpty() && !isHeader) {
                        rootHtml.append("<div class='doc-pb'></div>");
                    }
                    if (finishedP.plain.length() > 0) {
                        plainOut.append(finishedP.plain).append("\n\n");
                    }
                } else if ("tc".equals(local) && !cellStack.isEmpty() && !tableStack.isEmpty()) {
                    CellCtx cell = cellStack.pop();
                    TableCtx tbl = tableStack.peek();
                    tbl.cellCountInRow++;

                    StringBuilder tdStyle = new StringBuilder();
                    if (cell.bgColor != null) tdStyle.append("background:#").append(cell.bgColor).append(";");
                    if (cell.vAlign != null) tdStyle.append("vertical-align:").append(cell.vAlign).append(";");
                    if (cell.widthCss != null) tdStyle.append("width:").append(cell.widthCss).append(";");
                    if (cell.suppressBorders) tdStyle.append("border:none;");

                    String attrs = (cell.colSpan > 1 ? " colspan='" + cell.colSpan + "'" : "")
                            + (tdStyle.length() > 0 ? " style='" + tdStyle + "'" : "");
                    tbl.html.append("<td").append(attrs).append(">").append(cell.html).append("</td>");
                } else if ("tr".equals(local) && !tableStack.isEmpty()) {
                    tableStack.peek().html.append("</tr>");
                } else if ("tbl".equals(local) && !tableStack.isEmpty()) {
                    TableCtx finished = tableStack.pop();
                    String cls = finished.hasVisibleBorders ? "bordered" : "borderless";
                    StringBuilder colgroup = new StringBuilder();
                    if (!finished.gridCols.isEmpty()) {
                        int total = 0;
                        for (int gc : finished.gridCols) total += gc;
                        if (total > 0) {
                            colgroup.append("<colgroup>");
                            for (int gc : finished.gridCols) {
                                float pct = (gc * 100f) / total;
                                colgroup.append("<col style='width:").append(String.format(Locale.US, "%.2f", pct)).append("%;'/>");
                            }
                            colgroup.append("</colgroup>");
                        }
                    }
                    String tblHtml = "<table class='" + cls + "'>" + colgroup + finished.html + "</table>";
                    appendTarget(cellStack, tableStack, rootHtml, tblHtml);
                }
            }
            event = parser.next();
        }
        return rootHtml.toString();
    }

    private static void appendTarget(
            Deque<CellCtx> cellStack,
            Deque<TableCtx> tableStack,
            StringBuilder rootHtml,
            String fragment
    ) {
        if (!cellStack.isEmpty()) {
            cellStack.peek().html.append(fragment);
        } else if (!tableStack.isEmpty()) {
            tableStack.peek().html.append(fragment);
        } else {
            rootHtml.append(fragment);
        }
    }

    private static String buildWorksheetHtml(
            InputStream xmlStream,
            List<String> sharedStrings,
            StringBuilder plainOut
    ) throws Exception {
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        parser.setInput(xmlStream, "UTF-8");

        List<List<String>> rows = new ArrayList<>();
        List<String> currentRow = new ArrayList<>();
        Map<Integer, Float> colWidths = new HashMap<>();
        int maxCols = 0;
        String cellRef = null;
        String cellType = null;
        String cellValue = "";

        int event = parser.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                String local = localTagName(parser.getName());
                if ("col".equals(local)) {
                    try {
                        int min = Integer.parseInt(findAttrByLocal(parser, "min"));
                        int max = Integer.parseInt(findAttrByLocal(parser, "max"));
                        float w = Float.parseFloat(findAttrByLocal(parser, "width"));
                        float px = Math.max(48f, Math.min(340f, w * 8.2f));
                        for (int c = min - 1; c < max && c < 64; c++) {
                            colWidths.put(c, px);
                        }
                    } catch (Exception ignored) {
                    }
                } else if ("row".equals(local)) {
                    currentRow = new ArrayList<>();
                } else if ("c".equals(local)) {
                    cellRef = findAttrByLocal(parser, "r");
                    cellType = findAttrByLocal(parser, "t");
                    cellValue = "";
                } else if ("v".equals(local) || "t".equals(local)) {
                    cellValue = parser.nextText();
                }
            } else if (event == XmlPullParser.END_TAG) {
                String local = localTagName(parser.getName());
                if ("c".equals(local)) {
                    String resolved = cellValue;
                    if ("s".equals(cellType)) {
                        try {
                            int idx = Integer.parseInt(cellValue.trim());
                            if (idx >= 0 && idx < sharedStrings.size()) {
                                resolved = sharedStrings.get(idx);
                            }
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    int colIdx = cellRef != null ? colRefToIndex(cellRef) : currentRow.size();
                    while (currentRow.size() < colIdx) {
                        currentRow.add("");
                    }
                    currentRow.add(resolved);
                } else if ("row".equals(local)) {
                    if (!currentRow.isEmpty()) {
                        maxCols = Math.max(maxCols, currentRow.size());
                        rows.add(currentRow);
                        plainOut.append(String.join(" | ", currentRow)).append("\n");
                    }
                }
            }
            event = parser.next();
        }

        return buildGridTableHtml(rows, colWidths, plainOut);
    }

    private static SlideRenderResult buildPptxSlideHtml(
            InputStream xmlStream,
            Map<String, String> rels,
            Map<String, byte[]> entries,
            StringBuilder plainOut
    ) throws Exception {
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        parser.setInput(xmlStream, "UTF-8");

        StringBuilder html = new StringBuilder();
        StringBuilder paraHtml = new StringBuilder();
        StringBuilder paraPlain = new StringBuilder();
        String slideBg = null;

        boolean inBg = false;
        boolean isTitleShape = false;
        boolean inShape = false;
        boolean inPic = false;
        boolean inTbl = false;
        boolean inTr = false;
        boolean inTc = false;
        boolean inRun = false;
        boolean inRPr = false;
        boolean inPPr = false;
        boolean buNone = false;
        String pAlign = "";

        boolean rBold = false, rItalic = false, rUnderline = false;
        float rSizePt = 0f;
        String rColor = null;

        StringBuilder cellHtml = new StringBuilder();
        int picW = 0, picH = 0;

        int event = parser.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                String local = localTagName(parser.getName());
                if ("bg".equals(local)) {
                    inBg = true;
                } else if (inBg && "srgbClr".equals(local) && slideBg == null) {
                    String val = findAttrByLocal(parser, "val");
                    if (isValidHexColor(val)) slideBg = val;
                } else if ("sp".equals(local)) {
                    inShape = true;
                    isTitleShape = false;
                } else if ("pic".equals(local)) {
                    inPic = true;
                    picW = 0;
                    picH = 0;
                } else if (inPic && "ext".equals(local)) {
                    try {
                        String cx = findAttrByLocal(parser, "cx");
                        String cy = findAttrByLocal(parser, "cy");
                        if (cx != null) picW = (int) Math.round(Long.parseLong(cx) / EMU_PER_CSS_PX);
                        if (cy != null) picH = (int) Math.round(Long.parseLong(cy) / EMU_PER_CSS_PX);
                    } catch (Exception ignored) {
                    }
                } else if (inShape && "ph".equals(local)) {
                    String type = findAttrByLocal(parser, "type");
                    if ("title".equals(type) || "ctrTitle".equals(type)) {
                        isTitleShape = true;
                    }
                } else if ("tbl".equals(local)) {
                    inTbl = true;
                    html.append("<table>");
                } else if ("tr".equals(local) && inTbl) {
                    inTr = true;
                    html.append("<tr>");
                } else if ("tc".equals(local) && inTr) {
                    inTc = true;
                    cellHtml.setLength(0);
                } else if ("p".equals(local)) {
                    paraHtml.setLength(0);
                    paraPlain.setLength(0);
                    buNone = false;
                    pAlign = "";
                } else if ("pPr".equals(local)) {
                    inPPr = true;
                    String algn = findAttrByLocal(parser, "algn");
                    if ("ctr".equals(algn)) pAlign = "center";
                    else if ("r".equals(algn)) pAlign = "right";
                    else if ("just".equals(algn)) pAlign = "justify";
                } else if (inPPr && "buNone".equals(local)) {
                    buNone = true;
                } else if ("r".equals(local)) {
                    inRun = true;
                    rBold = false;
                    rItalic = false;
                    rUnderline = false;
                    rSizePt = 0f;
                    rColor = null;
                } else if ("rPr".equals(local) && inRun) {
                    inRPr = true;
                    String b = findAttrByLocal(parser, "b");
                    if ("1".equals(b) || "true".equalsIgnoreCase(b)) rBold = true;
                    String it = findAttrByLocal(parser, "i");
                    if ("1".equals(it) || "true".equalsIgnoreCase(it)) rItalic = true;
                    String u = findAttrByLocal(parser, "u");
                    if (u != null && !"none".equalsIgnoreCase(u)) rUnderline = true;
                    String sz = findAttrByLocal(parser, "sz");
                    if (sz != null) {
                        try {
                            rSizePt = Integer.parseInt(sz) / 100f;
                        } catch (Exception ignored) {
                        }
                    }
                } else if (inRPr && "srgbClr".equals(local)) {
                    String val = findAttrByLocal(parser, "val");
                    if (isValidHexColor(val)) rColor = val;
                } else if ("t".equals(local)) {
                    String text = parser.nextText();
                    paraPlain.append(text);
                    paraHtml.append(formatStyledSpan(text, rBold, rItalic, rUnderline, false, rColor, null, rSizePt, null));
                } else if ("blip".equals(local)) {
                    String rId = findAttrByLocal(parser, "embed");
                    if (rId == null) rId = findAttrByLocal(parser, "id");
                    String imgTag = buildEmbeddedImageHtml(rId, rels, entries, picW, picH, true);
                    if (!imgTag.isEmpty()) {
                        html.append(imgTag);
                    }
                }
            } else if (event == XmlPullParser.END_TAG) {
                String local = localTagName(parser.getName());
                if ("bg".equals(local)) {
                    inBg = false;
                } else if ("rPr".equals(local)) {
                    inRPr = false;
                } else if ("r".equals(local)) {
                    inRun = false;
                } else if ("pPr".equals(local)) {
                    inPPr = false;
                } else if ("p".equals(local) && paraHtml.length() > 0) {
                    String pContent = paraHtml.toString();
                    plainOut.append(paraPlain).append("\n");
                    String alignAttr = pAlign.isEmpty() ? "" : (" style='text-align:" + pAlign + ";'");
                    if (inTc) {
                        cellHtml.append("<div").append(alignAttr).append(">").append(pContent).append("</div>");
                    } else if (isTitleShape) {
                        html.append("<div class='slide-title'").append(alignAttr).append(">").append(pContent).append("</div>");
                    } else {
                        String prefix = (buNone || "center".equals(pAlign)) ? "" : "•&nbsp;";
                        html.append("<p").append(alignAttr).append(">").append(prefix).append(pContent).append("</p>");
                    }
                    paraHtml.setLength(0);
                    paraPlain.setLength(0);
                } else if ("tc".equals(local) && inTc) {
                    inTc = false;
                    html.append("<td>").append(cellHtml).append("</td>");
                } else if ("tr".equals(local) && inTr) {
                    inTr = false;
                    html.append("</tr>");
                } else if ("tbl".equals(local) && inTbl) {
                    inTbl = false;
                    html.append("</table>");
                } else if ("pic".equals(local)) {
                    inPic = false;
                } else if ("sp".equals(local)) {
                    inShape = false;
                }
            }
            event = parser.next();
        }
        return new SlideRenderResult(html.toString(), slideBg);
    }

    public static List<String> extractSharedStrings(InputStream xmlStream) throws Exception {
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        parser.setInput(xmlStream, "UTF-8");

        List<String> list = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean insideSi = false;
        int event = parser.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                String local = localTagName(parser.getName());
                if ("si".equals(local)) {
                    insideSi = true;
                    current.setLength(0);
                } else if (insideSi && "t".equals(local)) {
                    current.append(parser.nextText());
                }
            } else if (event == XmlPullParser.END_TAG && "si".equals(localTagName(parser.getName()))) {
                list.add(current.toString());
                insideSi = false;
            }
            event = parser.next();
        }
        return list;
    }

    private static List<String> extractWorkbookSheetNames(InputStream xmlStream) throws Exception {
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        parser.setInput(xmlStream, "UTF-8");

        List<String> names = new ArrayList<>();
        int event = parser.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && "sheet".equals(localTagName(parser.getName()))) {
                String name = findAttrByLocal(parser, "name");
                if (name != null) names.add(name);
            }
            event = parser.next();
        }
        return names;
    }

    private static Map<String, String> parseRelationships(InputStream xmlStream, String baseFolder) throws Exception {
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        parser.setInput(xmlStream, "UTF-8");

        Map<String, String> map = new HashMap<>();
        int event = parser.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && "Relationship".equals(localTagName(parser.getName()))) {
                String id = findAttrByLocal(parser, "Id");
                String target = findAttrByLocal(parser, "Target");
                if (id != null && target != null) {
                    map.put(id, normalizeZipTarget(baseFolder, Uri.decode(target)));
                }
            }
            event = parser.next();
        }
        return map;
    }

    private static String normalizeZipTarget(String baseFolder, String target) {
        String clean = target.replace("\\", "/");
        if (clean.startsWith("/")) {
            return clean.substring(1).toLowerCase(Locale.US);
        }
        String lowerClean = clean.toLowerCase(Locale.US);
        String lowerBase = baseFolder.toLowerCase(Locale.US);
        if (lowerClean.startsWith(lowerBase)) {
            return lowerClean;
        }
        if (clean.startsWith("../")) {
            String up = baseFolder;
            if (up.endsWith("/")) up = up.substring(0, up.length() - 1);
            int slash = up.lastIndexOf('/');
            String parent = (slash >= 0) ? up.substring(0, slash + 1) : "";
            return (parent + clean.substring(3)).toLowerCase(Locale.US);
        }
        return (baseFolder + clean).toLowerCase(Locale.US);
    }

    private static String buildEmbeddedImageHtml(
            String rId,
            Map<String, String> rels,
            Map<String, byte[]> entries,
            int widthPx,
            int heightPx,
            boolean isBlock
    ) {
        if (rId == null || !rels.containsKey(rId)) {
            return "";
        }
        String targetPath = rels.get(rId).toLowerCase(Locale.US);
        byte[] bytes = entries.get(targetPath);
        if (bytes == null) {
            int slash = targetPath.lastIndexOf('/');
            String fileOnly = (slash >= 0) ? targetPath.substring(slash) : targetPath;
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                if (e.getKey().endsWith(fileOnly)) {
                    bytes = e.getValue();
                    targetPath = e.getKey();
                    break;
                }
            }
        }
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_RAW_IMAGE_BYTES) {
            return "";
        }

        String mime = "image/png";
        if (targetPath.endsWith(".jpg") || targetPath.endsWith(".jpeg")) mime = "image/jpeg";
        else if (targetPath.endsWith(".webp")) mime = "image/webp";
        else if (targetPath.endsWith(".gif")) mime = "image/gif";

        byte[] outBytes = bytes;
        if (bytes.length > 250 * 1024 && !targetPath.endsWith(".gif")) {
            byte[] scaled = downscaleImageForHtml(bytes);
            if (scaled != null) {
                outBytes = scaled;
                mime = "image/jpeg";
            }
        }

        StringBuilder style = new StringBuilder();
        if (widthPx >= 12) {
            int cappedW = Math.min(686, widthPx);
            style.append("width:").append(cappedW).append("px;");
        }
        String cls = (isBlock || widthPx > 320) ? "img-block" : "img-inline";
        String b64 = Base64.encodeToString(outBytes, Base64.NO_WRAP);
        return "<img class='" + cls + "'" + (style.length() > 0 ? " style='" + style + "'" : "")
                + " src='data:" + mime + ";base64," + b64 + "'/>";
    }

    private static byte[] downscaleImageForHtml(byte[] rawBytes) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return null;
            }
            int sample = 1;
            while ((bounds.outWidth / sample) > TARGET_IMAGE_MAX_PX
                    || (bounds.outHeight / sample) > TARGET_IMAGE_MAX_PX) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.length, opts);
            if (bmp == null) return null;
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 82, baos);
            bmp.recycle();
            return baos.toByteArray();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String localTagName(String name) {
        if (name == null) return "";
        int colon = name.indexOf(':');
        return (colon >= 0) ? name.substring(colon + 1) : name;
    }

    private static String findAttrByLocal(XmlPullParser parser, String targetLocal) {
        int count = parser.getAttributeCount();
        for (int i = 0; i < count; i++) {
            String attrName = parser.getAttributeName(i);
            if (targetLocal.equals(attrName) || attrName.endsWith(":" + targetLocal)) {
                return parser.getAttributeValue(i);
            }
        }
        return null;
    }

    private static String formatStyledSpan(
            String text,
            boolean bold,
            boolean italic,
            boolean underline,
            boolean strike,
            String colorHex,
            String highlightBg,
            float sizePt,
            String fontFamily
    ) {
        String escaped = escapeHtml(text);
        StringBuilder style = new StringBuilder();
        if (bold) style.append("font-weight:700;");
        if (italic) style.append("font-style:italic;");
        if (underline && strike) style.append("text-decoration:underline line-through;");
        else if (underline) style.append("text-decoration:underline;");
        else if (strike) style.append("text-decoration:line-through;");
        if (colorHex != null) style.append("color:#").append(colorHex).append(";");
        if (highlightBg != null) style.append("background:").append(highlightBg).append(";padding:0 2px;");
        if (sizePt >= 6f && sizePt <= 72f) style.append("font-size:").append(sizePt).append("pt;");
        if (fontFamily != null) style.append("font-family:").append(fontFamily).append(";");
        if (style.length() == 0) return escaped;
        return "<span style='" + style + "'>" + escaped + "</span>";
    }

    private static String mapHighlightColor(String val) {
        if (val == null) return null;
        switch (val.toLowerCase(Locale.US)) {
            case "yellow": return "#FEF08A";
            case "green": return "#BBF7D0";
            case "cyan": return "#A5F3FC";
            case "magenta": return "#FBCFE8";
            case "red": return "#FECACA";
            case "blue": return "#BFDBFE";
            case "lightgray": return "#E2E8F0";
            default: return null;
        }
    }

    private static String mapFontFamily(String name) {
        String lower = name.toLowerCase(Locale.US);
        if (lower.contains("courier") || lower.contains("consolas") || lower.contains("mono")) {
            return "monospace";
        }
        if (lower.contains("times") || lower.contains("georgia") || lower.contains("cambria") || lower.contains("serif")) {
            return "Georgia,serif";
        }
        return "'Segoe UI',Roboto,Arial,sans-serif";
    }

    private static String resolveHeadingTag(String pStyle) {
        if (pStyle.contains("heading1") || pStyle.equals("title")) return "h1";
        if (pStyle.contains("heading2") || pStyle.equals("subtitle")) return "h2";
        if (pStyle.contains("heading3")) return "h3";
        return "p";
    }

    private static boolean isValidHexColor(String hex) {
        return hex != null && hex.matches("^[0-9a-fA-F]{6}$") && !"auto".equalsIgnoreCase(hex);
    }

    private static int colRefToIndex(String cellRef) {
        Matcher m = CELL_COL_PATTERN.matcher(cellRef.toUpperCase(Locale.US));
        if (!m.find()) return 0;
        String letters = m.group(1);
        int col = 0;
        for (int i = 0; i < letters.length(); i++) {
            col = col * 26 + (letters.charAt(i) - 'A' + 1);
        }
        return Math.max(0, col - 1);
    }

    private static String indexToColName(int index) {
        StringBuilder sb = new StringBuilder();
        int n = index;
        while (n >= 0) {
            sb.insert(0, (char) ('A' + (n % 26)));
            n = (n / 26) - 1;
        }
        return sb.toString();
    }

    private static boolean isNumeric(String val) {
        if (val == null || val.trim().isEmpty()) return false;
        try {
            Double.parseDouble(val.trim());
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static String escapeHtml(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder out = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': out.append("&amp;"); break;
                case '<': out.append("&lt;"); break;
                case '>': out.append("&gt;"); break;
                case '"': out.append("&quot;"); break;
                case '\'': out.append("&#39;"); break;
                default: out.append(c);
            }
        }
        return out.toString();
    }

    private static String wrapHtmlDocument(String viewport, String headStyle, String bodyHtml) {
        return "<!DOCTYPE html><html><head><meta name='viewport' content='" + viewport + "'/>"
                + headStyle + "</head><body>" + bodyHtml + "</body></html>";
    }

    private static Map<String, byte[]> readZipEntriesPrefix(ContentResolver resolver, Uri uri, String prefix)
            throws IOException {
        Map<String, byte[]> map = new HashMap<>();
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) throw new IOException("Cannot open file");
            try (ZipInputStream zis = new ZipInputStream(in)) {
                ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    String name = entry.getName();
                    if (name != null) {
                        String clean = name.startsWith("/") ? name.substring(1) : name;
                        String lower = clean.toLowerCase(Locale.US);
                        if (lower.startsWith(prefix)) {
                            map.put(lower, readLimitedBytes(zis));
                        }
                    }
                }
            }
        }
        return map;
    }

    private static byte[] readLimitedBytes(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int total = 0;
        int read;
        while ((read = in.read(buf)) != -1) {
            total += read;
            if (total > MAX_ZIP_ENTRY_BYTES) throw new IOException("Document entry too large");
            baos.write(buf, 0, read);
        }
        return baos.toByteArray();
    }

    private static int extractFirstInt(String text) {
        Matcher m = NUMBER_PATTERN.matcher(text);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }
}
