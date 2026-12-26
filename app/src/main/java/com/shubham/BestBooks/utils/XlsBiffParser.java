package com.shubham.BestBooks.utils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

/**
 * Pure-Java offline reader for legacy Excel 97-2003 (.xls) OLE2 / BIFF8 (and basic BIFF5) files.
 * Zero external dependencies — supports multi-sheet workbooks, SST with CONTINUE blocks,
 * NUMBER, RK, MULRK, LABELSST, LABEL, RSTRING, BOOLERR, FORMULA cached values, COLINFO widths,
 * and built-in/custom date number formats.
 */
public final class XlsBiffParser {

    private static final byte[] OLE2_MAGIC = {
            (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0,
            (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1
    };

    private static final int ENDOFCHAIN = 0xFFFFFFFE;
    private static final int FREESECT = 0xFFFFFFFF;
    private static final int MAX_STREAM_BYTES = 32 * 1024 * 1024;
    private static final int MAX_SHEETS = 50;

    // BIFF record IDs
    private static final int REC_BOF = 0x0809;
    private static final int REC_EOF = 0x000A;
    private static final int REC_DATE1904 = 0x0022;
    private static final int REC_CONTINUE = 0x003C;
    private static final int REC_CODEPAGE = 0x0042;
    private static final int REC_COLINFO = 0x007D;
    private static final int REC_BOUNDSHEET = 0x0085;
    private static final int REC_MULRK = 0x00BD;
    private static final int REC_RSTRING = 0x00D6;
    private static final int REC_XF = 0x00E0;
    private static final int REC_SST = 0x00FC;
    private static final int REC_LABELSST = 0x00FD;
    private static final int REC_FORMULA = 0x0006;
    private static final int REC_NUMBER = 0x0203;
    private static final int REC_LABEL = 0x0204;
    private static final int REC_BOOLERR = 0x0205;
    private static final int REC_STRING = 0x0207;
    private static final int REC_RK = 0x027E;
    private static final int REC_FORMAT = 0x041E;

    private static final class BoundSheet {
        final int offset;
        final int type;
        final String name;

        BoundSheet(int offset, int type, String name) {
            this.offset = offset;
            this.type = type;
            this.name = name;
        }
    }

    private static final class DirEntry {
        final String name;
        final int type; // 5 = root, 2 = stream
        final int startSector;
        final long size;

        DirEntry(String name, int type, int startSector, long size) {
            this.name = name;
            this.type = type;
            this.startSector = startSector;
            this.size = size;
        }
    }

    /**
     * Cursor that seamlessly spans a BIFF SST record and any immediately following CONTINUE records.
     */
    private static final class SstCursor {
        final List<byte[]> segments;
        int segIdx = 0;
        int pos = 0;

        SstCursor(List<byte[]> segments) {
            this.segments = segments;
        }

        private boolean ensureAvailable() {
            while (segIdx < segments.size() && pos >= segments.get(segIdx).length) {
                segIdx++;
                pos = 0;
            }
            return segIdx < segments.size();
        }

        int readU8() {
            if (!ensureAvailable()) return -1;
            return segments.get(segIdx)[pos++] & 0xFF;
        }

        int readU16() {
            int lo = readU8();
            int hi = readU8();
            if (lo < 0 || hi < 0) return -1;
            return lo | (hi << 8);
        }

        int readI32() {
            int b0 = readU8();
            int b1 = readU8();
            int b2 = readU8();
            int b3 = readU8();
            if (b0 < 0 || b1 < 0 || b2 < 0 || b3 < 0) return -1;
            return b0 | (b1 << 8) | (b2 << 16) | (b3 << 24);
        }

        void skip(int count) {
            int rem = count;
            while (rem > 0 && ensureAvailable()) {
                int avail = segments.get(segIdx).length - pos;
                int take = Math.min(avail, rem);
                pos += take;
                rem -= take;
            }
        }

        String readXlStringChars(int charCount, boolean highByte) {
            StringBuilder sb = new StringBuilder(charCount);
            int remaining = charCount;
            boolean currentHigh = highByte;
            while (remaining > 0) {
                if (segIdx >= segments.size()) break;
                if (pos >= segments.get(segIdx).length) {
                    segIdx++;
                    pos = 0;
                    if (segIdx >= segments.size()) break;
                    // BIFF8 rule: continuing a string into a CONTINUE record starts with a 1-byte option flag
                    int contFlag = segments.get(segIdx)[pos++] & 0xFF;
                    currentHigh = (contFlag & 0x01) != 0;
                    continue;
                }
                byte[] seg = segments.get(segIdx);
                int availBytes = seg.length - pos;
                if (currentHigh) {
                    int charsHere = Math.min(remaining, availBytes / 2);
                    if (charsHere == 0) {
                        // Odd trailing byte before boundary — advance to next segment safely
                        pos = seg.length;
                        continue;
                    }
                    sb.append(new String(seg, pos, charsHere * 2, StandardCharsets.UTF_16LE));
                    pos += charsHere * 2;
                    remaining -= charsHere;
                } else {
                    int charsHere = Math.min(remaining, availBytes);
                    for (int i = 0; i < charsHere; i++) {
                        sb.append((char) (seg[pos + i] & 0xFF));
                    }
                    pos += charsHere;
                    remaining -= charsHere;
                }
            }
            return sb.toString();
        }
    }

    private XlsBiffParser() {
    }

    public static boolean isOle2Header(byte[] bytes) {
        if (bytes == null || bytes.length < OLE2_MAGIC.length) {
            return false;
        }
        for (int i = 0; i < OLE2_MAGIC.length; i++) {
            if (bytes[i] != OLE2_MAGIC[i]) {
                return false;
            }
        }
        return true;
    }

    public static List<SpreadsheetHelper.ParsedSheet> parse(byte[] ole2Bytes) throws IOException {
        if (!isOle2Header(ole2Bytes) || ole2Bytes.length < 512) {
            throw new IOException("Not a valid OLE2 .xls file");
        }
        byte[] workbook = extractWorkbookStream(ole2Bytes);
        return parseBiffWorkbook(workbook);
    }

    private static byte[] extractWorkbookStream(byte[] file) throws IOException {
        int sectorShift = readU16(file, 30);
        if (sectorShift < 7 || sectorShift > 16) {
            throw new IOException("Invalid CFB sector size");
        }
        int sectorSize = 1 << sectorShift;
        int miniSectorShift = readU16(file, 32);
        int miniSectorSize = (miniSectorShift >= 4 && miniSectorShift <= sectorShift) ? (1 << miniSectorShift) : 64;

        int numFatSectors = readI32(file, 44);
        int firstDirSector = readI32(file, 48);
        int miniStreamCutoff = readI32(file, 56);
        if (miniStreamCutoff <= 0) miniStreamCutoff = 4096;
        int firstMiniFatSector = readI32(file, 60);
        int numMiniFatSectors = readI32(file, 64);
        int firstDifatSector = readI32(file, 68);
        int numDifatSectors = readI32(file, 72);

        // Build DIFAT list (109 inline entries + linked DIFAT sectors)
        List<Integer> difat = new ArrayList<>(Math.max(109, numFatSectors));
        for (int i = 0; i < 109 && difat.size() < numFatSectors; i++) {
            int sec = readI32(file, 76 + i * 4);
            if (sec == FREESECT || sec == ENDOFCHAIN) break;
            difat.add(sec);
        }
        int difatSec = firstDifatSector;
        int difatSteps = 0;
        int entriesPerDifat = (sectorSize / 4) - 1;
        while (difatSec >= 0 && difatSec != ENDOFCHAIN && difatSec != FREESECT
                && difatSteps < numDifatSectors && difatSteps < 1024 && difat.size() < numFatSectors) {
            int off = sectorOffset(difatSec, sectorSize);
            if (off < 0 || off + sectorSize > file.length) break;
            for (int i = 0; i < entriesPerDifat && difat.size() < numFatSectors; i++) {
                int sec = readI32(file, off + i * 4);
                if (sec == FREESECT || sec == ENDOFCHAIN) break;
                difat.add(sec);
            }
            difatSec = readI32(file, off + entriesPerDifat * 4);
            difatSteps++;
        }

        // Build FAT array
        int intsPerSector = sectorSize / 4;
        int[] fat = new int[difat.size() * intsPerSector];
        int fatPos = 0;
        for (int sec : difat) {
            int off = sectorOffset(sec, sectorSize);
            if (off < 0 || off + sectorSize > file.length) {
                for (int i = 0; i < intsPerSector; i++) fat[fatPos++] = ENDOFCHAIN;
                continue;
            }
            for (int i = 0; i < intsPerSector; i++) {
                fat[fatPos++] = readI32(file, off + i * 4);
            }
        }

        // Read Directory stream
        byte[] dirBytes = readFatChain(file, fat, firstDirSector, sectorSize, MAX_STREAM_BYTES);
        DirEntry rootEntry = null;
        DirEntry workbookEntry = null;
        for (int off = 0; off + 128 <= dirBytes.length; off += 128) {
            int nameByteLen = readU16(dirBytes, off + 64);
            int entryType = dirBytes[off + 66] & 0xFF;
            if (entryType == 0 || nameByteLen < 2 || nameByteLen > 64) {
                continue;
            }
            int charBytes = nameByteLen - 2; // strip trailing NUL
            String name = charBytes > 0
                    ? new String(dirBytes, off, charBytes, StandardCharsets.UTF_16LE)
                    : "";
            int startSec = readI32(dirBytes, off + 116);
            long size = (sectorSize == 512)
                    ? (readI32(dirBytes, off + 120) & 0xFFFFFFFFL)
                    : readI64(dirBytes, off + 120);
            if (entryType == 5) {
                rootEntry = new DirEntry(name, entryType, startSec, size);
            } else if (entryType == 2) {
                if ("workbook".equalsIgnoreCase(name)) {
                    workbookEntry = new DirEntry(name, entryType, startSec, size);
                } else if ("book".equalsIgnoreCase(name) && workbookEntry == null) {
                    workbookEntry = new DirEntry(name, entryType, startSec, size);
                }
            }
        }

        if (workbookEntry == null) {
            throw new IOException("No Workbook stream found in .xls file");
        }
        if (workbookEntry.size > MAX_STREAM_BYTES) {
            throw new IOException("Workbook stream is too large");
        }

        if (workbookEntry.size < miniStreamCutoff && rootEntry != null && numMiniFatSectors > 0) {
            byte[] miniFatBytes = readFatChain(file, fat, firstMiniFatSector, sectorSize, 4 * 1024 * 1024);
            int[] miniFat = new int[miniFatBytes.length / 4];
            for (int i = 0; i < miniFat.length; i++) {
                miniFat[i] = readI32(miniFatBytes, i * 4);
            }
            byte[] rootMiniStream = readFatChain(file, fat, rootEntry.startSector, sectorSize, MAX_STREAM_BYTES);
            return readMiniFatChain(rootMiniStream, miniFat, workbookEntry.startSector, miniSectorSize, (int) workbookEntry.size);
        }

        byte[] raw = readFatChain(file, fat, workbookEntry.startSector, sectorSize, (int) Math.min(workbookEntry.size, MAX_STREAM_BYTES));
        if (workbookEntry.size > 0 && raw.length > workbookEntry.size) {
            byte[] trimmed = new byte[(int) workbookEntry.size];
            System.arraycopy(raw, 0, trimmed, 0, trimmed.length);
            return trimmed;
        }
        return raw;
    }

    private static int sectorOffset(int sectorId, int sectorSize) {
        if (sectorId < 0) return -1;
        long off = ((long) sectorId + 1L) * sectorSize;
        if (off > Integer.MAX_VALUE) return -1;
        return (int) off;
    }

    private static byte[] readFatChain(byte[] file, int[] fat, int startSector, int sectorSize, int maxBytes) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Set<Integer> visited = new HashSet<>();
        int sec = startSector;
        while (sec >= 0 && sec != ENDOFCHAIN && sec != FREESECT && out.size() < maxBytes) {
            if (!visited.add(sec)) break;
            int off = sectorOffset(sec, sectorSize);
            if (off < 0 || off >= file.length) break;
            int take = Math.min(sectorSize, Math.min(file.length - off, maxBytes - out.size()));
            out.write(file, off, take);
            if (sec >= fat.length) break;
            sec = fat[sec];
        }
        return out.toByteArray();
    }

    private static byte[] readMiniFatChain(byte[] miniStream, int[] miniFat, int startMiniSector, int miniSectorSize, int targetSize) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, targetSize));
        Set<Integer> visited = new HashSet<>();
        int sec = startMiniSector;
        while (sec >= 0 && sec != ENDOFCHAIN && sec != FREESECT && out.size() < targetSize) {
            if (!visited.add(sec)) break;
            long offL = (long) sec * miniSectorSize;
            if (offL < 0 || offL >= miniStream.length) break;
            int off = (int) offL;
            int take = Math.min(miniSectorSize, Math.min(miniStream.length - off, targetSize - out.size()));
            out.write(miniStream, off, take);
            if (sec >= miniFat.length) break;
            sec = miniFat[sec];
        }
        return out.toByteArray();
    }

    private static List<SpreadsheetHelper.ParsedSheet> parseBiffWorkbook(byte[] wb) throws IOException {
        if (wb.length < 4) {
            throw new IOException("Empty BIFF workbook");
        }

        boolean isBiff8 = true;
        boolean date1904 = false;
        Charset codepageCharset = Charset.forName("ISO-8859-1");
        List<BoundSheet> boundSheets = new ArrayList<>();
        List<String> sharedStrings = new ArrayList<>();
        Map<Integer, String> customFormats = new HashMap<>();
        List<Integer> xfNumFmtIds = new ArrayList<>();

        // Pass 1: Workbook globals
        int pos = 0;
        boolean seenFirstBof = false;
        while (pos + 4 <= wb.length) {
            int recId = readU16(wb, pos);
            int recLen = readU16(wb, pos + 2);
            int dataStart = pos + 4;
            int dataEnd = dataStart + recLen;
            if (dataEnd > wb.length) break;

            if (recId == REC_BOF) {
                if (seenFirstBof) break;
                seenFirstBof = true;
                if (recLen >= 2) {
                    int ver = readU16(wb, dataStart);
                    isBiff8 = (ver >= 0x0600);
                }
            } else if (recId == REC_EOF) {
                break;
            } else if (recId == REC_DATE1904 && recLen >= 2) {
                date1904 = readU16(wb, dataStart) == 1;
            } else if (recId == REC_CODEPAGE && recLen >= 2) {
                int cp = readU16(wb, dataStart);
                codepageCharset = mapCodepage(cp);
            } else if (recId == REC_FORMAT && recLen >= 5) {
                int fmtId = readU16(wb, dataStart);
                String fmt = isBiff8
                        ? readXlUnicodeString16(wb, dataStart + 2, recLen - 2)
                        : readBiff5ShortString(wb, dataStart + 2, recLen - 2, codepageCharset);
                customFormats.put(fmtId, fmt);
            } else if (recId == REC_XF && recLen >= 4) {
                int numFmtId = readU16(wb, dataStart + 2);
                xfNumFmtIds.add(numFmtId);
            } else if (recId == REC_BOUNDSHEET && recLen >= 8) {
                int sheetOffset = readI32(wb, dataStart);
                int sheetType = wb[dataStart + 5] & 0xFF;
                String name = isBiff8
                        ? readShortXlUnicodeString(wb, dataStart + 6, recLen - 6)
                        : readBiff5ShortString(wb, dataStart + 6, recLen - 6, codepageCharset);
                if (sheetType == 0x00 && sheetOffset >= 0 && sheetOffset < wb.length && boundSheets.size() < MAX_SHEETS) {
                    boundSheets.add(new BoundSheet(sheetOffset, sheetType, name));
                }
            } else if (recId == REC_SST) {
                List<byte[]> segments = new ArrayList<>();
                byte[] firstSeg = new byte[recLen];
                System.arraycopy(wb, dataStart, firstSeg, 0, recLen);
                segments.add(firstSeg);
                int nextPos = dataEnd;
                while (nextPos + 4 <= wb.length) {
                    int nId = readU16(wb, nextPos);
                    int nLen = readU16(wb, nextPos + 2);
                    if (nId != REC_CONTINUE || nextPos + 4 + nLen > wb.length) break;
                    byte[] seg = new byte[nLen];
                    System.arraycopy(wb, nextPos + 4, seg, 0, nLen);
                    segments.add(seg);
                    nextPos += 4 + nLen;
                }
                sharedStrings = parseSstSegments(segments);
                pos = nextPos;
                continue;
            }
            pos = dataEnd;
        }

        if (boundSheets.isEmpty()) {
            // Single-sheet BIFF fallback: try parsing directly from offset 0
            boundSheets.add(new BoundSheet(0, 0, "Sheet 1"));
        }

        List<SpreadsheetHelper.ParsedSheet> parsedSheets = new ArrayList<>();
        for (int i = 0; i < boundSheets.size(); i++) {
            BoundSheet bs = boundSheets.get(i);
            String fallbackName = "Sheet " + (i + 1);
            String sheetName = (bs.name == null || bs.name.trim().isEmpty()) ? fallbackName : bs.name;
            parsedSheets.add(parseWorksheet(wb, bs.offset, sheetName, isBiff8, date1904,
                    codepageCharset, sharedStrings, xfNumFmtIds, customFormats));
        }
        return parsedSheets;
    }

    private static List<String> parseSstSegments(List<byte[]> segments) {
        SstCursor cursor = new SstCursor(segments);
        int totalStrings = cursor.readI32();
        int uniqueStrings = cursor.readI32();
        if (uniqueStrings < 0 || uniqueStrings > 500_000) {
            return Collections.emptyList();
        }
        List<String> result = new ArrayList<>(Math.min(uniqueStrings, 1024));
        for (int i = 0; i < uniqueStrings && totalStrings >= 0; i++) {
            int charCount = cursor.readU16();
            int flags = cursor.readU8();
            if (charCount < 0 || flags < 0) break;
            boolean highByte = (flags & 0x01) != 0;
            boolean hasExtSt = (flags & 0x04) != 0;
            boolean hasRich = (flags & 0x08) != 0;

            int rtRunCount = hasRich ? Math.max(0, cursor.readU16()) : 0;
            int extSize = hasExtSt ? Math.max(0, cursor.readI32()) : 0;

            String text = cursor.readXlStringChars(charCount, highByte);
            result.add(text);

            if (rtRunCount > 0) cursor.skip(rtRunCount * 4);
            if (extSize > 0) cursor.skip(extSize);
        }
        return result;
    }

    private static SpreadsheetHelper.ParsedSheet parseWorksheet(
            byte[] wb,
            int startOffset,
            String sheetName,
            boolean isBiff8,
            boolean date1904,
            Charset codepageCharset,
            List<String> sharedStrings,
            List<Integer> xfNumFmtIds,
            Map<Integer, String> customFormats
    ) {
        Map<Integer, Map<Integer, String>> grid = new HashMap<>();
        Map<Integer, Float> colWidths = new HashMap<>();
        int maxRow = -1;
        int maxCol = -1;
        boolean truncated = false;

        int bofDepth = 0;
        int pos = startOffset;
        int pendingFormulaRow = -1;
        int pendingFormulaCol = -1;

        while (pos + 4 <= wb.length) {
            int recId = readU16(wb, pos);
            int recLen = readU16(wb, pos + 2);
            int d = pos + 4;
            int nextPos = d + recLen;
            if (nextPos > wb.length) break;

            if (recId == REC_BOF) {
                bofDepth++;
            } else if (recId == REC_EOF) {
                bofDepth--;
                if (bofDepth <= 0) break;
            } else if (bofDepth <= 1) {
                if (recId == REC_COLINFO && recLen >= 6) {
                    int firstCol = readU16(wb, d);
                    int lastCol = readU16(wb, d + 2);
                    int widthUnits = readU16(wb, d + 4); // 1/256th char width
                    float px = Math.max(48f, Math.min(340f, (widthUnits / 256f) * 8.2f));
                    for (int c = firstCol; c <= lastCol && c < SpreadsheetHelper.MAX_COLS; c++) {
                        colWidths.put(c, px);
                    }
                } else if (recId == REC_LABELSST && recLen >= 10) {
                    int row = readU16(wb, d);
                    int col = readU16(wb, d + 2);
                    int sstIdx = readI32(wb, d + 6);
                    if (sstIdx >= 0 && sstIdx < sharedStrings.size()) {
                        truncated |= putCell(grid, row, col, sharedStrings.get(sstIdx));
                        if (row < SpreadsheetHelper.MAX_ROWS && col < SpreadsheetHelper.MAX_COLS) {
                            maxRow = Math.max(maxRow, row);
                            maxCol = Math.max(maxCol, col);
                        }
                    }
                } else if ((recId == REC_LABEL || recId == REC_RSTRING) && recLen >= 8) {
                    int row = readU16(wb, d);
                    int col = readU16(wb, d + 2);
                    String val = isBiff8
                            ? readXlUnicodeString16(wb, d + 6, recLen - 6)
                            : readBiff5LongString(wb, d + 6, recLen - 6, codepageCharset);
                    truncated |= putCell(grid, row, col, val);
                    if (row < SpreadsheetHelper.MAX_ROWS && col < SpreadsheetHelper.MAX_COLS) {
                        maxRow = Math.max(maxRow, row);
                        maxCol = Math.max(maxCol, col);
                    }
                } else if (recId == REC_NUMBER && recLen >= 14) {
                    int row = readU16(wb, d);
                    int col = readU16(wb, d + 2);
                    int xf = readU16(wb, d + 4);
                    double num = Double.longBitsToDouble(readI64(wb, d + 6));
                    truncated |= putCell(grid, row, col, formatNumericCell(num, xf, date1904, xfNumFmtIds, customFormats));
                    if (row < SpreadsheetHelper.MAX_ROWS && col < SpreadsheetHelper.MAX_COLS) {
                        maxRow = Math.max(maxRow, row);
                        maxCol = Math.max(maxCol, col);
                    }
                } else if (recId == REC_RK && recLen >= 10) {
                    int row = readU16(wb, d);
                    int col = readU16(wb, d + 2);
                    int xf = readU16(wb, d + 4);
                    double num = decodeRk(readI32(wb, d + 6));
                    truncated |= putCell(grid, row, col, formatNumericCell(num, xf, date1904, xfNumFmtIds, customFormats));
                    if (row < SpreadsheetHelper.MAX_ROWS && col < SpreadsheetHelper.MAX_COLS) {
                        maxRow = Math.max(maxRow, row);
                        maxCol = Math.max(maxCol, col);
                    }
                } else if (recId == REC_MULRK && recLen >= 6) {
                    int row = readU16(wb, d);
                    int firstCol = readU16(wb, d + 2);
                    int lastCol = readU16(wb, d + recLen - 2);
                    int count = (recLen - 6) / 6;
                    for (int k = 0; k < count; k++) {
                        int col = firstCol + k;
                        if (col > lastCol) break;
                        int xf = readU16(wb, d + 4 + k * 6);
                        double num = decodeRk(readI32(wb, d + 4 + k * 6 + 2));
                        truncated |= putCell(grid, row, col, formatNumericCell(num, xf, date1904, xfNumFmtIds, customFormats));
                        if (row < SpreadsheetHelper.MAX_ROWS && col < SpreadsheetHelper.MAX_COLS) {
                            maxRow = Math.max(maxRow, row);
                            maxCol = Math.max(maxCol, col);
                        }
                    }
                } else if (recId == REC_BOOLERR && recLen >= 8) {
                    int row = readU16(wb, d);
                    int col = readU16(wb, d + 2);
                    int val = wb[d + 6] & 0xFF;
                    int isErr = wb[d + 7] & 0xFF;
                    String s = (isErr == 0) ? (val != 0 ? "TRUE" : "FALSE") : excelErrorText(val);
                    truncated |= putCell(grid, row, col, s);
                    if (row < SpreadsheetHelper.MAX_ROWS && col < SpreadsheetHelper.MAX_COLS) {
                        maxRow = Math.max(maxRow, row);
                        maxCol = Math.max(maxCol, col);
                    }
                } else if (recId == REC_FORMULA && recLen >= 14) {
                    int row = readU16(wb, d);
                    int col = readU16(wb, d + 2);
                    int xf = readU16(wb, d + 4);
                    int b6 = wb[d + 12] & 0xFF;
                    int b7 = wb[d + 13] & 0xFF;
                    pendingFormulaRow = -1;
                    pendingFormulaCol = -1;
                    if (b6 == 0xFF && b7 == 0xFF) {
                        int kind = wb[d + 6] & 0xFF;
                        if (kind == 0x00) {
                            pendingFormulaRow = row;
                            pendingFormulaCol = col;
                        } else if (kind == 0x01) {
                            truncated |= putCell(grid, row, col, (wb[d + 8] & 0xFF) != 0 ? "TRUE" : "FALSE");
                        } else if (kind == 0x02) {
                            truncated |= putCell(grid, row, col, excelErrorText(wb[d + 8] & 0xFF));
                        }
                    } else {
                        double num = Double.longBitsToDouble(readI64(wb, d + 6));
                        truncated |= putCell(grid, row, col, formatNumericCell(num, xf, date1904, xfNumFmtIds, customFormats));
                    }
                    if (row < SpreadsheetHelper.MAX_ROWS && col < SpreadsheetHelper.MAX_COLS) {
                        maxRow = Math.max(maxRow, row);
                        maxCol = Math.max(maxCol, col);
                    }
                } else if (recId == REC_STRING && pendingFormulaRow >= 0 && recLen >= 2) {
                    String val = isBiff8
                            ? readXlUnicodeString16(wb, d, recLen)
                            : readBiff5LongString(wb, d, recLen, codepageCharset);
                    truncated |= putCell(grid, pendingFormulaRow, pendingFormulaCol, val);
                    pendingFormulaRow = -1;
                    pendingFormulaCol = -1;
                } else if (recId != REC_CONTINUE) {
                    pendingFormulaRow = -1;
                    pendingFormulaCol = -1;
                }
            }
            pos = nextPos;
        }

        if (maxRow < 0 || maxCol < 0) {
            return new SpreadsheetHelper.ParsedSheet(sheetName, Collections.emptyList(), colWidths, truncated);
        }

        int totalRows = Math.min(maxRow + 1, SpreadsheetHelper.MAX_ROWS);
        int totalCols = Math.min(maxCol + 1, SpreadsheetHelper.MAX_COLS);
        List<List<String>> rows = new ArrayList<>(totalRows);
        for (int r = 0; r < totalRows; r++) {
            Map<Integer, String> rowMap = grid.get(r);
            List<String> rowList = new ArrayList<>(totalCols);
            if (rowMap != null) {
                for (int c = 0; c < totalCols; c++) {
                    String v = rowMap.get(c);
                    rowList.add(v != null ? v : "");
                }
            }
            rows.add(rowList);
        }
        return new SpreadsheetHelper.ParsedSheet(sheetName, rows, colWidths, truncated);
    }

    private static boolean putCell(Map<Integer, Map<Integer, String>> grid, int row, int col, String value) {
        if (row < 0 || col < 0 || row >= SpreadsheetHelper.MAX_ROWS || col >= SpreadsheetHelper.MAX_COLS) {
            return true;
        }
        Map<Integer, String> rowMap = grid.get(row);
        if (rowMap == null) {
            rowMap = new HashMap<>();
            grid.put(row, rowMap);
        }
        rowMap.put(col, value != null ? value : "");
        return false;
    }

    private static double decodeRk(int rk) {
        boolean div100 = (rk & 0x01) != 0;
        boolean isInt = (rk & 0x02) != 0;
        double val;
        if (isInt) {
            val = rk >> 2;
        } else {
            long bits = ((long) (rk & 0xFFFFFFFC)) << 32;
            val = Double.longBitsToDouble(bits);
        }
        return div100 ? (val / 100.0) : val;
    }

    private static String formatNumericCell(
            double value,
            int xfIndex,
            boolean date1904,
            List<Integer> xfNumFmtIds,
            Map<Integer, String> customFormats
    ) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return "";
        }
        if (xfIndex >= 0 && xfIndex < xfNumFmtIds.size()) {
            int fmtId = xfNumFmtIds.get(xfIndex);
            if (isDateFormat(fmtId, customFormats.get(fmtId)) && value >= 0 && value < 2958466) {
                return formatExcelSerialDate(value, date1904, isTimeOnlyFormat(fmtId, customFormats.get(fmtId)));
            }
        }
        if (value == Math.rint(value) && Math.abs(value) < 1e15) {
            return String.valueOf((long) value);
        }
        String formatted = String.format(Locale.US, "%.6f", value);
        int end = formatted.length();
        while (end > 0 && formatted.charAt(end - 1) == '0') end--;
        if (end > 0 && formatted.charAt(end - 1) == '.') end--;
        return formatted.substring(0, end);
    }

    private static boolean isDateFormat(int fmtId, String pattern) {
        if ((fmtId >= 14 && fmtId <= 22) || (fmtId >= 45 && fmtId <= 47)) {
            return true;
        }
        if (pattern == null || pattern.isEmpty()) {
            return false;
        }
        // Strip quoted literals and bracketed conditions like [Red] or [$USD]
        String cleaned = pattern.replaceAll("\"[^\"]*\"", "")
                .replaceAll("\\[[^\\]]*\\]", "")
                .replaceAll("\\\\.", "")
                .toLowerCase(Locale.US);
        return (cleaned.contains("yy") || cleaned.contains("dd") || cleaned.contains("mm/"))
                && !cleaned.contains("#") && !cleaned.contains("0.0");
    }

    private static boolean isTimeOnlyFormat(int fmtId, String pattern) {
        if (fmtId >= 18 && fmtId <= 21 || (fmtId >= 45 && fmtId <= 47)) {
            return true;
        }
        if (pattern == null) return false;
        String lower = pattern.toLowerCase(Locale.US);
        return lower.contains("hh") && !lower.contains("yy") && !lower.contains("dd");
    }

    private static String formatExcelSerialDate(double serial, boolean date1904, boolean timeOnly) {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US);
        cal.clear();
        if (date1904) {
            cal.set(1904, Calendar.JANUARY, 1, 0, 0, 0);
        } else {
            cal.set(1899, Calendar.DECEMBER, 30, 0, 0, 0);
            if (serial < 60 && serial >= 1) {
                cal.add(Calendar.DAY_OF_MONTH, 1);
            }
        }
        int days = (int) Math.floor(serial);
        int millisOfDay = (int) Math.round((serial - days) * 86_400_000.0);
        cal.add(Calendar.DAY_OF_MONTH, days);
        cal.add(Calendar.MILLISECOND, millisOfDay);

        SimpleDateFormat sdf;
        if (timeOnly) {
            sdf = new SimpleDateFormat("HH:mm", Locale.US);
        } else if (millisOfDay >= 60_000) {
            sdf = new SimpleDateFormat("dd MMM yyyy HH:mm", Locale.US);
        } else {
            sdf = new SimpleDateFormat("dd MMM yyyy", Locale.US);
        }
        sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
        return sdf.format(cal.getTime());
    }

    private static String excelErrorText(int code) {
        switch (code) {
            case 0x00: return "#NULL!";
            case 0x07: return "#DIV/0!";
            case 0x0F: return "#VALUE!";
            case 0x17: return "#REF!";
            case 0x1D: return "#NAME?";
            case 0x24: return "#NUM!";
            case 0x2A: return "#N/A";
            default: return "#ERR";
        }
    }

    private static String readShortXlUnicodeString(byte[] data, int off, int maxLen) {
        if (maxLen < 2) return "";
        int charCount = data[off] & 0xFF;
        int flags = data[off + 1] & 0xFF;
        boolean highByte = (flags & 0x01) != 0;
        int p = off + 2;
        int avail = maxLen - 2;
        if (highByte) {
            int chars = Math.min(charCount, avail / 2);
            return chars > 0 ? new String(data, p, chars * 2, StandardCharsets.UTF_16LE) : "";
        }
        int chars = Math.min(charCount, avail);
        return chars > 0 ? new String(data, p, chars, Charset.forName("ISO-8859-1")) : "";
    }

    private static String readXlUnicodeString16(byte[] data, int off, int maxLen) {
        if (maxLen < 3) return "";
        int charCount = readU16(data, off);
        int flags = data[off + 2] & 0xFF;
        boolean highByte = (flags & 0x01) != 0;
        boolean hasExt = (flags & 0x04) != 0;
        boolean hasRich = (flags & 0x08) != 0;
        int p = off + 3;
        if (hasRich) p += 2;
        if (hasExt) p += 4;
        int avail = (off + maxLen) - p;
        if (avail <= 0) return "";
        if (highByte) {
            int chars = Math.min(charCount, avail / 2);
            return chars > 0 ? new String(data, p, chars * 2, StandardCharsets.UTF_16LE) : "";
        }
        int chars = Math.min(charCount, avail);
        return chars > 0 ? new String(data, p, chars, Charset.forName("ISO-8859-1")) : "";
    }

    private static String readBiff5ShortString(byte[] data, int off, int maxLen, Charset cs) {
        if (maxLen < 1) return "";
        int len = Math.min(data[off] & 0xFF, maxLen - 1);
        return len > 0 ? new String(data, off + 1, len, cs) : "";
    }

    private static String readBiff5LongString(byte[] data, int off, int maxLen, Charset cs) {
        if (maxLen < 2) return "";
        int len = Math.min(readU16(data, off), maxLen - 2);
        return len > 0 ? new String(data, off + 2, len, cs) : "";
    }

    private static Charset mapCodepage(int cp) {
        try {
            if (cp == 1200) return StandardCharsets.UTF_16LE;
            if (cp == 65001) return StandardCharsets.UTF_8;
            if (cp == 1252) return Charset.forName("windows-1252");
        } catch (Exception ignored) {
        }
        return Charset.forName("ISO-8859-1");
    }

    private static int readU16(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    private static int readI32(byte[] b, int off) {
        return (b[off] & 0xFF)
                | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16)
                | ((b[off + 3] & 0xFF) << 24);
    }

    private static long readI64(byte[] b, int off) {
        long lo = readI32(b, off) & 0xFFFFFFFFL;
        long hi = readI32(b, off + 4) & 0xFFFFFFFFL;
        return lo | (hi << 32);
    }
}
