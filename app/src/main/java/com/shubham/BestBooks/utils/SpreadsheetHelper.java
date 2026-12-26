package com.shubham.BestBooks.utils;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * Pure-Java offline parsers for CSV/TSV, Excel 2003 XML SpreadsheetML, and HTML tables saved as .xls.
 */
public final class SpreadsheetHelper {

    public static final int MAX_ROWS = 10_000;
    public static final int MAX_COLS = 200;

    private static final Pattern TABLE_PATTERN = Pattern.compile("(?is)<table\\b[^>]*>.*?</table>");
    private static final Pattern ROW_PATTERN = Pattern.compile("(?is)<tr\\b[^>]*>(.*?)</tr>");
    private static final Pattern CELL_PATTERN = Pattern.compile("(?is)<(td|th)\\b([^>]*)>(.*?)</\\1>");
    private static final Pattern COLSPAN_PATTERN = Pattern.compile("(?i)colspan\\s*=\\s*[\"']?(\\d+)");
    private static final Pattern TAG_PATTERN = Pattern.compile("(?is)<[^>]+>");
    private static final Pattern NUMERIC_ENTITY_PATTERN = Pattern.compile("&#(x?[0-9a-fA-F]+);");

    public static final class ParsedSheet {
        public final String name;
        public final List<List<String>> rows;
        public final Map<Integer, Float> colWidths;
        public final boolean truncated;

        public ParsedSheet(String name, List<List<String>> rows, Map<Integer, Float> colWidths, boolean truncated) {
            this.name = (name == null || name.trim().isEmpty()) ? "Sheet 1" : name.trim();
            this.rows = rows != null ? rows : Collections.emptyList();
            this.colWidths = colWidths != null ? colWidths : Collections.emptyMap();
            this.truncated = truncated;
        }
    }

    private SpreadsheetHelper() {
    }

    /**
     * Parses RFC 4180 CSV/TSV text (quoted fields, escaped quotes, embedded newlines, BOM strip).
     * Pass {@code forcedDelimiter = 0} to auto-detect among ',', ';', and '\t'.
     */
    public static ParsedSheet parseDelimitedText(String rawText, char forcedDelimiter, String sheetName) {
        if (rawText == null || rawText.isEmpty()) {
            return new ParsedSheet(sheetName, Collections.emptyList(), Collections.emptyMap(), false);
        }
        String text = rawText;
        if (text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        char delimiter = forcedDelimiter != 0 ? forcedDelimiter : detectDelimiter(text);

        List<List<String>> rows = new ArrayList<>();
        List<String> currentRow = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        boolean rowHasContent = false;
        boolean truncated = false;

        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < len && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    field.append(c);
                }
            } else {
                if (c == '"' && field.length() == 0) {
                    inQuotes = true;
                    rowHasContent = true;
                } else if (c == delimiter) {
                    if (currentRow.size() < MAX_COLS) {
                        currentRow.add(field.toString());
                    }
                    field.setLength(0);
                    rowHasContent = true;
                } else if (c == '\r' || c == '\n') {
                    if (c == '\r' && i + 1 < len && text.charAt(i + 1) == '\n') {
                        i++;
                    }
                    if (rowHasContent || field.length() > 0) {
                        if (currentRow.size() < MAX_COLS) {
                            currentRow.add(field.toString());
                        }
                        rows.add(currentRow);
                        if (rows.size() >= MAX_ROWS) {
                            truncated = (i + 1 < len);
                            field.setLength(0);
                            currentRow = new ArrayList<>();
                            rowHasContent = false;
                            break;
                        }
                        currentRow = new ArrayList<>();
                        field.setLength(0);
                        rowHasContent = false;
                    }
                } else {
                    field.append(c);
                    rowHasContent = true;
                }
            }
        }
        if (!truncated && (rowHasContent || field.length() > 0 || !currentRow.isEmpty())) {
            if (currentRow.size() < MAX_COLS) {
                currentRow.add(field.toString());
            }
            rows.add(currentRow);
        }

        return new ParsedSheet(sheetName, rows, Collections.emptyMap(), truncated);
    }

    private static char detectDelimiter(String text) {
        char[] candidates = {',', ';', '\t'};
        int[] totals = new int[candidates.length];
        int sampleLimit = Math.min(text.length(), 8192);
        int linesSeen = 0;
        boolean inQuotes = false;

        for (int i = 0; i < sampleLimit && linesSeen < 10; i++) {
            char c = text.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (!inQuotes) {
                if (c == '\n') {
                    linesSeen++;
                } else {
                    for (int k = 0; k < candidates.length; k++) {
                        if (c == candidates[k]) {
                            totals[k]++;
                        }
                    }
                }
            }
        }
        int bestIdx = 0;
        for (int k = 1; k < candidates.length; k++) {
            if (totals[k] > totals[bestIdx]) {
                bestIdx = k;
            }
        }
        return totals[bestIdx] > 0 ? candidates[bestIdx] : ',';
    }

    /**
     * Parses Excel 2003 XML SpreadsheetML (often exported with a .xls extension by ERPs and banks).
     */
    public static List<ParsedSheet> parseSpreadsheetMlXml(byte[] xmlBytes) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(false);
        dbf.setExpandEntityReferences(false);
        trySetFeature(dbf, "http://apache.org/xml/features/disallow-doctype-decl", true);
        trySetFeature(dbf, "http://xml.org/sax/features/external-general-entities", false);
        trySetFeature(dbf, "http://xml.org/sax/features/external-parameter-entities", false);

        Document doc = dbf.newDocumentBuilder().parse(new InputSource(new ByteArrayInputStream(xmlBytes)));
        List<ParsedSheet> sheets = new ArrayList<>();
        NodeList allNodes = doc.getElementsByTagName("*");

        int sheetCounter = 0;
        for (int i = 0; i < allNodes.getLength(); i++) {
            Node n = allNodes.item(i);
            if (!(n instanceof Element)) {
                continue;
            }
            if (!"worksheet".equals(localName(n.getNodeName()))) {
                continue;
            }
            sheetCounter++;
            Element ws = (Element) n;
            String sheetName = getAttrByLocal(ws, "Name");
            if (sheetName == null || sheetName.trim().isEmpty()) {
                sheetName = "Sheet " + sheetCounter;
            }
            List<List<String>> rows = new ArrayList<>();
            boolean truncated = false;

            Element table = findFirstDirectOrNestedChild(ws, "table");
            if (table != null) {
                NodeList children = table.getChildNodes();
                for (int r = 0; r < children.getLength(); r++) {
                    Node rowNode = children.item(r);
                    if (!(rowNode instanceof Element) || !"row".equals(localName(rowNode.getNodeName()))) {
                        continue;
                    }
                    if (rows.size() >= MAX_ROWS) {
                        truncated = true;
                        break;
                    }
                    List<String> rowVals = new ArrayList<>();
                    NodeList cells = rowNode.getChildNodes();
                    for (int c = 0; c < cells.getLength(); c++) {
                        Node cellNode = cells.item(c);
                        if (!(cellNode instanceof Element) || !"cell".equals(localName(cellNode.getNodeName()))) {
                            continue;
                        }
                        Element cell = (Element) cellNode;
                        String idxAttr = getAttrByLocal(cell, "Index");
                        if (idxAttr != null) {
                            try {
                                int targetIdx = Math.max(0, Integer.parseInt(idxAttr.trim()) - 1);
                                while (rowVals.size() < targetIdx && rowVals.size() < MAX_COLS) {
                                    rowVals.add("");
                                }
                            } catch (NumberFormatException ignored) {
                            }
                        }
                        Element data = findFirstDirectOrNestedChild(cell, "data");
                        String val = data != null ? data.getTextContent() : "";
                        if (rowVals.size() < MAX_COLS) {
                            rowVals.add(val != null ? val : "");
                        }
                    }
                    rows.add(rowVals);
                }
            }
            sheets.add(new ParsedSheet(sheetName, rows, Collections.emptyMap(), truncated));
        }
        return sheets;
    }

    /**
     * Extracts HTML tables (commonly saved as .xls by bank statements, GST/ERP portals, and web apps).
     */
    public static List<ParsedSheet> parseHtmlTablesAsSheets(String html) {
        List<ParsedSheet> sheets = new ArrayList<>();
        if (html == null || html.isEmpty()) {
            return sheets;
        }
        Matcher tblMatcher = TABLE_PATTERN.matcher(html);
        int tableIndex = 0;
        while (tblMatcher.find() && sheets.size() < 20) {
            String tblHtml = tblMatcher.group();
            List<List<String>> rows = new ArrayList<>();
            boolean truncated = false;

            Matcher rowMatcher = ROW_PATTERN.matcher(tblHtml);
            while (rowMatcher.find()) {
                if (rows.size() >= MAX_ROWS) {
                    truncated = true;
                    break;
                }
                List<String> rowVals = new ArrayList<>();
                Matcher cellMatcher = CELL_PATTERN.matcher(rowMatcher.group(1));
                while (cellMatcher.find() && rowVals.size() < MAX_COLS) {
                    String attrs = cellMatcher.group(2);
                    String rawContent = cellMatcher.group(3);
                    String text = decodeHtmlEntities(TAG_PATTERN.matcher(rawContent).replaceAll(" "))
                            .replace('\u00A0', ' ')
                            .replaceAll("\\s+", " ")
                            .trim();
                    int span = 1;
                    Matcher spanMatcher = COLSPAN_PATTERN.matcher(attrs);
                    if (spanMatcher.find()) {
                        try {
                            span = Math.max(1, Math.min(20, Integer.parseInt(spanMatcher.group(1))));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    rowVals.add(text);
                    for (int s = 1; s < span && rowVals.size() < MAX_COLS; s++) {
                        rowVals.add("");
                    }
                }
                if (!rowVals.isEmpty()) {
                    rows.add(rowVals);
                }
            }
            if (!rows.isEmpty()) {
                tableIndex++;
                sheets.add(new ParsedSheet("Sheet " + tableIndex, rows, Collections.emptyMap(), truncated));
            }
        }
        return sheets;
    }

    private static String decodeHtmlEntities(String s) {
        if (s == null || s.indexOf('&') < 0) {
            return s == null ? "" : s;
        }
        String out = s.replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&nbsp;", " ");
        Matcher m = NUMERIC_ENTITY_PATTERN.matcher(out);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            try {
                String code = m.group(1);
                int cp = code.startsWith("x") || code.startsWith("X")
                        ? Integer.parseInt(code.substring(1), 16)
                        : Integer.parseInt(code, 10);
                m.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(cp))));
            } catch (Exception e) {
                m.appendReplacement(sb, Matcher.quoteReplacement(m.group(0)));
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static Element findFirstDirectOrNestedChild(Element parent, String targetLocal) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n instanceof Element && targetLocal.equals(localName(n.getNodeName()))) {
                return (Element) n;
            }
        }
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n instanceof Element) {
                Element found = findFirstDirectOrNestedChild((Element) n, targetLocal);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static String localName(String tag) {
        if (tag == null) return "";
        int colon = tag.indexOf(':');
        return (colon >= 0 ? tag.substring(colon + 1) : tag).toLowerCase(Locale.US);
    }

    private static String getAttrByLocal(Element el, String targetLocal) {
        String lowerTarget = targetLocal.toLowerCase(Locale.US);
        for (int i = 0; i < el.getAttributes().getLength(); i++) {
            Node attr = el.getAttributes().item(i);
            String name = attr.getNodeName();
            String local = localName(name);
            if (lowerTarget.equals(local)) {
                return attr.getNodeValue();
            }
        }
        return null;
    }

    private static void trySetFeature(DocumentBuilderFactory dbf, String feature, boolean value) {
        try {
            dbf.setFeature(feature, value);
        } catch (Exception ignored) {
        }
    }

    /**
     * Checks whether raw bytes begin with Excel 2003 XML or HTML table markers.
     */
    public static boolean looksLikeSpreadsheetXml(String textStart) {
        if (textStart == null) return false;
        String lower = textStart.toLowerCase(Locale.US);
        return lower.contains("<workbook") && (lower.contains("<worksheet") || lower.contains("urn:schemas-microsoft-com:office:spreadsheet"));
    }

    public static boolean looksLikeHtmlTable(String textStart) {
        if (textStart == null) return false;
        String lower = textStart.toLowerCase(Locale.US);
        return lower.contains("<table") && (lower.contains("<tr") || lower.contains("<td") || lower.contains("<th"));
    }

    @SuppressWarnings("unused")
    public static boolean isSpreadsheetExtension(String fileName) {
        if (fileName == null) return false;
        String lower = fileName.toLowerCase(Locale.US);
        return lower.endsWith(".csv") || lower.endsWith(".tsv")
                || lower.endsWith(".xls") || lower.endsWith(".xlsx")
                || lower.endsWith(".xlsm") || lower.endsWith(".xltx");
    }

    @SuppressWarnings("unused")
    public static List<ParsedSheet> parseStreamUnused(InputStream ignored) {
        return Collections.emptyList();
    }
}
