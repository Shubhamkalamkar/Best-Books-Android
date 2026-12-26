package com.shubham.BestBooks.utils;

import android.graphics.Color;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.w3c.dom.Document;
import org.xml.sax.InputSource;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

/**
 * Pretty-prints and lightly syntax-highlights JSON and XML files completely offline.
 */
public final class TextFormatHelper {

    private static final int MAX_HIGHLIGHT_CHARS = 120_000;

    private static final Pattern JSON_KEY_PATTERN = Pattern.compile("\"(\\\\.|[^\"\\\\])*\"\\s*(?=:)");
    private static final Pattern JSON_STRING_PATTERN = Pattern.compile(":\\s*(\"(?:\\\\.|[^\"\\\\])*\")");
    private static final Pattern JSON_LITERAL_PATTERN = Pattern.compile("\\b(true|false|null)\\b|-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?");

    private static final Pattern XML_TAG_PATTERN = Pattern.compile("</?[A-Za-z0-9_.:-]+|/?>");
    private static final Pattern XML_ATTR_PATTERN = Pattern.compile("\\s([A-Za-z0-9_.:-]+)=");
    private static final Pattern XML_VALUE_PATTERN = Pattern.compile("=\"([^\"]*)\"");
    private static final Pattern XML_COMMENT_PATTERN = Pattern.compile("<!--[\\s\\S]*?-->");

    private TextFormatHelper() {
    }

    public static boolean isJsonFile(String fileName, String content) {
        if (fileName != null && fileName.toLowerCase(Locale.US).endsWith(".json")) {
            return true;
        }
        String trimmed = content == null ? "" : content.trim();
        return (trimmed.startsWith("{") && trimmed.endsWith("}"))
                || (trimmed.startsWith("[") && trimmed.endsWith("]"));
    }

    public static boolean isXmlFile(String fileName, String content) {
        if (fileName != null) {
            String lower = fileName.toLowerCase(Locale.US);
            if (lower.endsWith(".xml") || lower.endsWith(".html") || lower.endsWith(".htm") || lower.endsWith(".svg")) {
                return true;
            }
        }
        String trimmed = content == null ? "" : content.trim();
        return trimmed.startsWith("<?xml") || (trimmed.startsWith("<") && trimmed.endsWith(">"));
    }

    public static String prettyPrintJson(String raw) {
        if (raw == null) {
            return "";
        }
        try {
            Object parsed = new JSONTokener(raw.trim()).nextValue();
            if (parsed instanceof JSONObject) {
                return ((JSONObject) parsed).toString(2);
            } else if (parsed instanceof JSONArray) {
                return ((JSONArray) parsed).toString(2);
            }
        } catch (Exception ignored) {
        }
        return raw;
    }

    public static String prettyPrintXml(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "";
        }
        try {
            DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
            dbf.setExpandEntityReferences(false);
            dbf.setNamespaceAware(false);
            trySetFeature(dbf, "http://apache.org/xml/features/disallow-doctype-decl", true);
            trySetFeature(dbf, "http://xml.org/sax/features/external-general-entities", false);
            trySetFeature(dbf, "http://xml.org/sax/features/external-parameter-entities", false);

            Document doc = dbf.newDocumentBuilder().parse(new InputSource(new StringReader(raw)));
            Transformer transformer = TransformerFactory.newInstance().newTransformer();
            transformer.setOutputProperty(OutputKeys.INDENT, "yes");
            transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, raw.trim().startsWith("<?xml") ? "no" : "yes");
            transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");

            StringWriter writer = new StringWriter();
            transformer.transform(new DOMSource(doc), new StreamResult(writer));
            String out = writer.toString().trim();
            return out.isEmpty() ? raw : out;
        } catch (Exception ignored) {
            return raw;
        }
    }

    public static CharSequence highlightJson(String text, boolean isDark) {
        if (text == null || text.length() > MAX_HIGHLIGHT_CHARS) {
            return text == null ? "" : text;
        }
        SpannableStringBuilder sb = new SpannableStringBuilder(text);
        int keyColor = isDark ? Color.parseColor("#93C5FD") : Color.parseColor("#1D4ED8");
        int strColor = isDark ? Color.parseColor("#86EFAC") : Color.parseColor("#047857");
        int numColor = isDark ? Color.parseColor("#FDBA74") : Color.parseColor("#B45309");

        applyColor(sb, JSON_LITERAL_PATTERN, numColor, 0);
        applyColor(sb, JSON_STRING_PATTERN, strColor, 1);
        applyColor(sb, JSON_KEY_PATTERN, keyColor, 0);
        return sb;
    }

    public static CharSequence highlightXml(String text, boolean isDark) {
        if (text == null || text.length() > MAX_HIGHLIGHT_CHARS) {
            return text == null ? "" : text;
        }
        SpannableStringBuilder sb = new SpannableStringBuilder(text);
        int tagColor = isDark ? Color.parseColor("#FCA5A5") : Color.parseColor("#B91C1C");
        int attrColor = isDark ? Color.parseColor("#93C5FD") : Color.parseColor("#1D4ED8");
        int valColor = isDark ? Color.parseColor("#86EFAC") : Color.parseColor("#047857");
        int commentColor = isDark ? Color.parseColor("#94A3B8") : Color.parseColor("#64748B");

        applyColor(sb, XML_TAG_PATTERN, tagColor, 0);
        applyColor(sb, XML_ATTR_PATTERN, attrColor, 1);
        applyColor(sb, XML_VALUE_PATTERN, valColor, 1);
        applyColor(sb, XML_COMMENT_PATTERN, commentColor, 0);
        return sb;
    }

    private static void applyColor(SpannableStringBuilder sb, Pattern pattern, int color, int group) {
        Matcher m = pattern.matcher(sb);
        while (m.find()) {
            int start = m.start(group);
            int end = m.end(group);
            if (start >= 0 && end > start) {
                sb.setSpan(new ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
    }

    private static void trySetFeature(DocumentBuilderFactory dbf, String feature, boolean value) {
        try {
            dbf.setFeature(feature, value);
        } catch (Exception ignored) {
        }
    }
}
