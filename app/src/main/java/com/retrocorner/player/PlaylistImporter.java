package com.retrocorner.player;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import java.io.ByteArrayOutputStream;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Parses popular playlist formats (M3U, M3U8, PLS, XSPF, WPL, ZPL, ASX, JSPF, TXT, CSV, TSV)
 * and matches hardcoded paths or track metadata against the local music library.
 */
public final class PlaylistImporter {
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Charset UTF16_LE = Charset.forName("UTF-16LE");
    private static final Charset UTF16_BE = Charset.forName("UTF-16BE");
    private static final Charset WIN1252 = resolveFallbackCharset();

    private static final String[] AUDIO_EXTENSIONS = {
            ".flac", ".mp3", ".m4a", ".aac", ".ogg", ".opus", ".wav", ".wma", ".alac", ".aiff", ".aif", ".ape", ".wv"
    };

    private static final String[] PLAYLIST_EXTENSIONS = {
            ".m3u", ".m3u8", ".pls", ".xspf", ".wpl", ".zpl", ".asx", ".jspf", ".txt", ".csv", ".tsv"
    };

    private static final Pattern LEADING_TRACK_NUM =
            Pattern.compile("^\\s*(?:\\d{1,3}(?:[-.]\\d{1,3})?\\s*[-._)]+\\s*|\\d{1,3}\\s+)");
    private static final Pattern XML_TRACK_BLOCK =
            Pattern.compile("(?is)<track\\b[^>]*>(.*?)</track>");
    private static final Pattern XML_TAG_LOCATION =
            Pattern.compile("(?is)<location\\b[^>]*>(.*?)</location>");
    private static final Pattern XML_TAG_TITLE =
            Pattern.compile("(?is)<title\\b[^>]*>(.*?)</title>");
    private static final Pattern XML_TAG_CREATOR =
            Pattern.compile("(?is)<creator\\b[^>]*>(.*?)</creator>");
    private static final Pattern XML_TAG_ALBUM =
            Pattern.compile("(?is)<album\\b[^>]*>(.*?)</album>");
    private static final Pattern WPL_MEDIA_TAG =
            Pattern.compile("(?is)<media\\b([^>]*)/?>");
    private static final Pattern ASX_ENTRY_BLOCK =
            Pattern.compile("(?is)<entry\\b[^>]*>(.*?)</entry>");
    private static final Pattern ASX_REF_TAG =
            Pattern.compile("(?is)<ref\\b([^>]*)/?>");
    private static final Pattern ASX_AUTHOR_TAG =
            Pattern.compile("(?is)<author\\b[^>]*>(.*?)</author>");
    private static final Pattern XML_ATTR_PATTERN =
            Pattern.compile("(?is)([a-zA-Z_:][a-zA-Z0-9_.:-]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')");

    private PlaylistImporter() {}

    public static final class Entry {
        public final String rawPath;
        public final String titleHint;
        public final String artistHint;
        public final String albumHint;

        public Entry(String rawPath, String titleHint, String artistHint, String albumHint) {
            this.rawPath = rawPath;
            this.titleHint = titleHint;
            this.artistHint = artistHint;
            this.albumHint = albumHint;
        }
    }

    public static final class ParsedPlaylist {
        public final String name;
        public final List<Entry> entries;

        public ParsedPlaylist(String name, List<Entry> entries) {
            this.name = name;
            this.entries = entries;
        }
    }

    public static final class ImportResult {
        public final String playlistName;
        public final List<Track> matchedTracks;
        public final int totalEntries;
        public final int notFoundCount;

        public ImportResult(String playlistName, List<Track> matchedTracks, int totalEntries, int notFoundCount) {
            this.playlistName = playlistName;
            this.matchedTracks = matchedTracks;
            this.totalEntries = totalEntries;
            this.notFoundCount = notFoundCount;
        }
    }

    private static Charset resolveFallbackCharset() {
        try {
            return Charset.forName("windows-1252");
        } catch (Throwable ignored) {
            return Charset.forName("ISO-8859-1");
        }
    }

    public static boolean isPlaylistFileName(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.US);
        for (String ext : PLAYLIST_EXTENSIONS) {
            if (lower.endsWith(ext)) return true;
        }
        return false;
    }

    public static String formatNotFoundMessage(int notFoundCount) {
        return notFoundCount == 1 ? "1 track not found" : (notFoundCount + " tracks not found");
    }

    public static String decodeBytes(byte[] raw, String fileName) {
        if (raw == null || raw.length == 0) return "";
        if (raw.length >= 3 && (raw[0] & 0xFF) == 0xEF && (raw[1] & 0xFF) == 0xBB && (raw[2] & 0xFF) == 0xBF) {
            return new String(raw, 3, raw.length - 3, UTF8);
        }
        if (raw.length >= 2 && (raw[0] & 0xFF) == 0xFF && (raw[1] & 0xFF) == 0xFE) {
            return new String(raw, 2, raw.length - 2, UTF16_LE);
        }
        if (raw.length >= 2 && (raw[0] & 0xFF) == 0xFE && (raw[1] & 0xFF) == 0xFF) {
            return new String(raw, 2, raw.length - 2, UTF16_BE);
        }
        CharsetDecoder decoder = UTF8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            CharBuffer cb = decoder.decode(ByteBuffer.wrap(raw));
            return cb.toString();
        } catch (CharacterCodingException e) {
            return new String(raw, WIN1252);
        }
    }

    public static ImportResult importPlaylist(String content, String fileName, List<Track> libraryTracks) {
        ParsedPlaylist parsed = parse(content, fileName);
        LibraryIndex index = new LibraryIndex(libraryTracks);
        List<Track> matched = new ArrayList<Track>();
        int notFound = 0;

        for (Entry entry : parsed.entries) {
            Track t = index.match(entry);
            if (t != null) {
                matched.add(t);
            } else {
                notFound++;
            }
        }
        return new ImportResult(parsed.name, matched, parsed.entries.size(), notFound);
    }

    public static ParsedPlaylist parse(String content, String fileName) {
        String text = content != null ? stripLeadingBom(content) : "";
        String lowerExt = getExtensionLower(fileName);
        String trimmed = text.trim();
        String trimmedLower = trimmed.toLowerCase(Locale.US);
        String defaultName = derivePlaylistName(fileName);

        ParsedPlaylist result;
        if (".m3u".equals(lowerExt) || ".m3u8".equals(lowerExt)
                || trimmedLower.startsWith("#extm3u") || trimmedLower.contains("\n#extinf:")
                || trimmedLower.startsWith("#extinf:")) {
            result = parseM3u(text, defaultName);
        } else if (".pls".equals(lowerExt) || trimmedLower.contains("[playlist]")) {
            result = parsePls(text, defaultName);
        } else if (".xspf".equals(lowerExt)
                || (trimmedLower.contains("<playlist") && trimmedLower.contains("<tracklist"))) {
            result = parseXspf(text, defaultName);
        } else if (".wpl".equals(lowerExt) || ".zpl".equals(lowerExt)
                || (trimmedLower.contains("<smil") && trimmedLower.contains("<media"))) {
            result = parseWpl(text, defaultName);
        } else if (".asx".equals(lowerExt) || trimmedLower.contains("<asx")) {
            result = parseAsx(text, defaultName);
        } else if (".jspf".equals(lowerExt) || ".json".equals(lowerExt)
                || (trimmed.startsWith("{") && trimmedLower.contains("\"track\""))) {
            result = parseJspf(text, defaultName);
        } else {
            result = parseTextOrDelimited(text, lowerExt, defaultName);
        }

        String finalName = result.name != null ? result.name.trim() : "";
        if (finalName.length() == 0) finalName = defaultName;
        return new ParsedPlaylist(finalName, result.entries);
    }

    private static ParsedPlaylist parseM3u(String text, String defaultName) {
        String name = defaultName;
        List<Entry> entries = new ArrayList<Entry>();
        String pendingTitle = null;
        String pendingArtist = null;

        String[] lines = splitLines(text);
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.length() == 0) continue;
            if (line.startsWith("#")) {
                if (line.regionMatches(true, 0, "#PLAYLIST:", 0, 10)) {
                    String plName = line.substring(10).trim();
                    if (plName.length() > 0) name = plName;
                } else if (line.regionMatches(true, 0, "#EXTINF:", 0, 8)) {
                    int comma = line.indexOf(',');
                    if (comma >= 0 && comma + 1 < line.length()) {
                        String display = line.substring(comma + 1).trim();
                        String[] split = splitArtistTitle(display);
                        if (split != null) {
                            pendingArtist = split[0];
                            pendingTitle = split[1];
                        } else if (display.length() > 0) {
                            pendingArtist = null;
                            pendingTitle = display;
                        }
                    }
                }
                continue;
            }
            entries.add(new Entry(line, pendingTitle, pendingArtist, null));
            pendingTitle = null;
            pendingArtist = null;
        }
        return new ParsedPlaylist(name, entries);
    }

    private static ParsedPlaylist parsePls(String text, String defaultName) {
        String name = defaultName;
        Map<Integer, String> files = new TreeMap<Integer, String>();
        Map<Integer, String> titles = new HashMap<Integer, String>();

        String[] lines = splitLines(text);
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.length() == 0 || line.startsWith("[") || line.startsWith("#") || line.startsWith(";")) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String key = line.substring(0, eq).trim();
            String val = line.substring(eq + 1).trim();
            String keyLower = key.toLowerCase(Locale.US);

            if ("playlistname".equals(keyLower) || "x-gnome-title".equals(keyLower)) {
                if (val.length() > 0) name = val;
            } else if (keyLower.startsWith("file")) {
                int idx = parseTrailingInt(keyLower.substring(4));
                if (idx > 0 && val.length() > 0) {
                    files.put(idx, val);
                }
            } else if (keyLower.startsWith("title")) {
                int idx = parseTrailingInt(keyLower.substring(5));
                if (idx > 0 && val.length() > 0) {
                    titles.put(idx, val);
                }
            }
        }

        List<Entry> entries = new ArrayList<Entry>(files.size());
        for (Map.Entry<Integer, String> fe : files.entrySet()) {
            String titleLine = titles.get(fe.getKey());
            String artistHint = null;
            String titleHint = titleLine;
            if (titleLine != null) {
                String[] split = splitArtistTitle(titleLine);
                if (split != null) {
                    artistHint = split[0];
                    titleHint = split[1];
                }
            }
            entries.add(new Entry(fe.getValue(), titleHint, artistHint, null));
        }
        return new ParsedPlaylist(name, entries);
    }

    private static ParsedPlaylist parseXspf(String text, String defaultName) {
        try {
            Document doc = parseXmlSafely(text);
            if (doc != null && doc.getDocumentElement() != null) {
                Element root = doc.getDocumentElement();
                String name = defaultName;
                NodeList children = root.getChildNodes();
                for (int i = 0; i < children.getLength(); i++) {
                    Node n = children.item(i);
                    if (n.getNodeType() == Node.ELEMENT_NODE && "title".equalsIgnoreCase(n.getNodeName())) {
                        String t = trimToNull(n.getTextContent());
                        if (t != null) {
                            name = t;
                            break;
                        }
                    }
                }
                List<Entry> entries = new ArrayList<Entry>();
                NodeList trackNodes = root.getElementsByTagName("*");
                for (int i = 0; i < trackNodes.getLength(); i++) {
                    Element el = (Element) trackNodes.item(i);
                    if (!"track".equalsIgnoreCase(el.getNodeName())) continue;
                    String location = firstChildText(el, "location");
                    String title = firstChildText(el, "title");
                    String creator = firstChildText(el, "creator");
                    String album = firstChildText(el, "album");
                    if (location != null || title != null) {
                        entries.add(new Entry(location, title, creator, album));
                    }
                }
                if (!entries.isEmpty()) {
                    return new ParsedPlaylist(name, entries);
                }
            }
        } catch (Throwable ignored) {}

        // Regex fallback for malformed XML
        String name = defaultName;
        int trackListPos = text.toLowerCase(Locale.US).indexOf("<tracklist");
        String headerPart = trackListPos > 0 ? text.substring(0, trackListPos) : text;
        String headerTitle = matchFirstGroup(XML_TAG_TITLE, headerPart);
        if (headerTitle != null) {
            String unescaped = trimToNull(unescapeXml(headerTitle));
            if (unescaped != null) name = unescaped;
        }
        List<Entry> entries = new ArrayList<Entry>();
        Matcher m = XML_TRACK_BLOCK.matcher(text);
        while (m.find()) {
            String block = m.group(1);
            String loc = unescapeXmlOrNull(matchFirstGroup(XML_TAG_LOCATION, block));
            String title = unescapeXmlOrNull(matchFirstGroup(XML_TAG_TITLE, block));
            String creator = unescapeXmlOrNull(matchFirstGroup(XML_TAG_CREATOR, block));
            String album = unescapeXmlOrNull(matchFirstGroup(XML_TAG_ALBUM, block));
            if (loc != null || title != null) {
                entries.add(new Entry(loc, title, creator, album));
            }
        }
        return new ParsedPlaylist(name, entries);
    }

    private static ParsedPlaylist parseWpl(String text, String defaultName) {
        String name = defaultName;
        String title = unescapeXmlOrNull(matchFirstGroup(XML_TAG_TITLE, text));
        if (title != null) name = title;

        List<Entry> entries = new ArrayList<Entry>();
        Matcher m = WPL_MEDIA_TAG.matcher(text);
        while (m.find()) {
            Map<String, String> attrs = parseAttributes(m.group(1));
            String src = attrs.get("src");
            String trackTitle = attrs.get("tracktitle");
            String trackArtist = attrs.get("trackartist");
            String albumTitle = attrs.get("albumtitle");
            if (src != null || trackTitle != null) {
                entries.add(new Entry(src, trackTitle, trackArtist, albumTitle));
            }
        }
        return new ParsedPlaylist(name, entries);
    }

    private static ParsedPlaylist parseAsx(String text, String defaultName) {
        String name = defaultName;
        int firstEntry = text.toLowerCase(Locale.US).indexOf("<entry");
        String header = firstEntry > 0 ? text.substring(0, firstEntry) : text;
        String topTitle = unescapeXmlOrNull(matchFirstGroup(XML_TAG_TITLE, header));
        if (topTitle != null) name = topTitle;

        List<Entry> entries = new ArrayList<Entry>();
        Matcher m = ASX_ENTRY_BLOCK.matcher(text);
        while (m.find()) {
            String block = m.group(1);
            String href = null;
            Matcher rm = ASX_REF_TAG.matcher(block);
            if (rm.find()) {
                Map<String, String> attrs = parseAttributes(rm.group(1));
                href = attrs.get("href");
            }
            String title = unescapeXmlOrNull(matchFirstGroup(XML_TAG_TITLE, block));
            String author = unescapeXmlOrNull(matchFirstGroup(ASX_AUTHOR_TAG, block));
            if (href != null || title != null) {
                entries.add(new Entry(href, title, author, null));
            }
        }
        return new ParsedPlaylist(name, entries);
    }

    private static ParsedPlaylist parseJspf(String text, String defaultName) {
        Object rootObj;
        try {
            rootObj = new MiniJsonParser(text).parseValue();
        } catch (Throwable ignored) {
            return new ParsedPlaylist(defaultName, Collections.<Entry>emptyList());
        }
        if (!(rootObj instanceof Map)) {
            return new ParsedPlaylist(defaultName, Collections.<Entry>emptyList());
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> root = (Map<String, Object>) rootObj;
        Map<String, Object> playlistMap = asMap(root.get("playlist"));
        if (playlistMap == null) playlistMap = root;

        String name = asNonEmptyString(playlistMap.get("title"));
        if (name == null) name = defaultName;

        List<Entry> entries = new ArrayList<Entry>();
        List<Object> tracks = asList(playlistMap.get("track"));
        if (tracks != null) {
            for (Object item : tracks) {
                Map<String, Object> tm = asMap(item);
                if (tm == null) continue;
                String loc = extractJsonLocation(tm.get("location"));
                String title = asNonEmptyString(tm.get("title"));
                String creator = asNonEmptyString(tm.get("creator"));
                String album = asNonEmptyString(tm.get("album"));
                if (loc != null || title != null) {
                    entries.add(new Entry(loc, title, creator, album));
                }
            }
        }
        return new ParsedPlaylist(name, entries);
    }

    private static ParsedPlaylist parseTextOrDelimited(String text, String lowerExt, String defaultName) {
        String[] lines = splitLines(text);
        List<String> nonEmpty = new ArrayList<String>();
        for (String line : lines) {
            if (line.trim().length() > 0) {
                nonEmpty.add(line);
            }
        }
        if (nonEmpty.isEmpty()) {
            return new ParsedPlaylist(defaultName, Collections.<Entry>emptyList());
        }

        String firstLine = nonEmpty.get(0);
        if (firstLine.indexOf('\t') >= 0) {
            List<Entry> tsvEntries = tryParseDelimited(nonEmpty, '\t', true);
            if (tsvEntries != null) {
                return new ParsedPlaylist(defaultName, tsvEntries);
            }
        }
        if (".csv".equals(lowerExt)) {
            List<Entry> csvEntries = tryParseDelimited(nonEmpty, ',', false);
            if (csvEntries != null) {
                return new ParsedPlaylist(defaultName, csvEntries);
            }
        }

        List<Entry> entries = new ArrayList<Entry>();
        for (String raw : nonEmpty) {
            String line = raw.trim();
            if (line.startsWith("#") || line.startsWith("//")) continue;
            if (looksLikePathOrFilename(line)) {
                entries.add(new Entry(line, null, null, null));
            } else {
                String[] split = splitArtistTitle(line);
                if (split != null) {
                    entries.add(new Entry(null, split[1], split[0], null));
                } else {
                    entries.add(new Entry(null, line, null, null));
                }
            }
        }
        return new ParsedPlaylist(defaultName, entries);
    }

    private static List<Entry> tryParseDelimited(List<String> lines, char sep, boolean isTab) {
        List<String> headers = splitDelimitedRow(lines.get(0), sep);
        int locCol = -1;
        int nameCol = -1;
        int artistCol = -1;
        int albumCol = -1;

        for (int i = 0; i < headers.size(); i++) {
            String h = headers.get(i).trim().toLowerCase(Locale.US);
            if ("location".equals(h) || "path".equals(h) || "file".equals(h) || "filepath".equals(h) || "uri".equals(h)) {
                if (locCol < 0) locCol = i;
            } else if ("name".equals(h) || "title".equals(h) || "track".equals(h) || "song".equals(h)) {
                if (nameCol < 0) nameCol = i;
            } else if ("artist".equals(h) || "creator".equals(h) || "album artist".equals(h)) {
                if (artistCol < 0) artistCol = i;
            } else if ("album".equals(h)) {
                if (albumCol < 0) albumCol = i;
            }
        }

        boolean looksLikeHeader = (locCol >= 0) || (nameCol >= 0 && (artistCol >= 0 || albumCol >= 0 || !isTab));
        if (!looksLikeHeader) return null;

        List<Entry> entries = new ArrayList<Entry>();
        for (int i = 1; i < lines.size(); i++) {
            List<String> cols = splitDelimitedRow(lines.get(i), sep);
            String loc = colAt(cols, locCol);
            String title = colAt(cols, nameCol);
            String artist = colAt(cols, artistCol);
            String album = colAt(cols, albumCol);
            if (loc != null || title != null) {
                entries.add(new Entry(loc, title, artist, album));
            }
        }
        return entries;
    }

    private static String colAt(List<String> cols, int idx) {
        if (idx < 0 || idx >= cols.size()) return null;
        return trimToNull(cols.get(idx));
    }

    private static List<String> splitDelimitedRow(String line, char sep) {
        List<String> cols = new ArrayList<String>();
        StringBuilder sb = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    sb.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (c == sep && !inQuotes) {
                cols.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        cols.add(sb.toString());
        return cols;
    }

    private static boolean looksLikePathOrFilename(String line) {
        String stripped = stripQuotes(line);
        if (stripped.contains("/") || stripped.contains("\\")) return true;
        String lower = stripped.toLowerCase(Locale.US);
        if (lower.startsWith("file:")) return true;
        return endsWithAudioExtension(lower);
    }

    private static boolean endsWithAudioExtension(String lower) {
        for (String ext : AUDIO_EXTENSIONS) {
            if (lower.endsWith(ext)) return true;
        }
        return false;
    }

    private static String stripLeadingBom(String s) {
        if (s.length() > 0 && s.charAt(0) == '\uFEFF') {
            return s.substring(1);
        }
        return s;
    }

    private static String[] splitLines(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
    }

    private static String[] splitArtistTitle(String display) {
        if (display == null) return null;
        int sep = display.indexOf(" - ");
        if (sep <= 0 || sep + 3 >= display.length()) return null;
        String left = display.substring(0, sep).trim();
        String right = display.substring(sep + 3).trim();
        if (left.length() == 0 || right.length() == 0) return null;
        return new String[]{left, right};
    }

    private static int parseTrailingInt(String digits) {
        try {
            return Integer.parseInt(digits.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String getExtensionLower(String fileName) {
        if (fileName == null) return "";
        int dot = fileName.lastIndexOf('.');
        if (dot < 0) return "";
        return fileName.substring(dot).toLowerCase(Locale.US);
    }

    private static String derivePlaylistName(String fileName) {
        if (fileName == null || fileName.trim().length() == 0) {
            return "Imported Playlist";
        }
        String clean = fileName.replace('\\', '/');
        int slash = clean.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < clean.length()) {
            clean = clean.substring(slash + 1);
        }
        int dot = clean.lastIndexOf('.');
        if (dot > 0) {
            clean = clean.substring(0, dot);
        }
        clean = clean.trim();
        return clean.length() > 0 ? clean : "Imported Playlist";
    }

    private static Document parseXmlSafely(String xml) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        try { dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true); } catch (Throwable ignored) {}
        try { dbf.setFeature("http://xml.org/sax/features/external-general-entities", false); } catch (Throwable ignored) {}
        try { dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false); } catch (Throwable ignored) {}
        try { dbf.setExpandEntityReferences(false); } catch (Throwable ignored) {}
        DocumentBuilder db = dbf.newDocumentBuilder();
        return db.parse(new InputSource(new StringReader(xml)));
    }

    private static String firstChildText(Element parent, String tagName) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() == Node.ELEMENT_NODE && tagName.equalsIgnoreCase(n.getNodeName())) {
                return trimToNull(n.getTextContent());
            }
        }
        return null;
    }

    private static String matchFirstGroup(Pattern p, String input) {
        if (input == null) return null;
        Matcher m = p.matcher(input);
        if (m.find()) {
            return trimToNull(m.group(1));
        }
        return null;
    }

    private static Map<String, String> parseAttributes(String attrText) {
        Map<String, String> map = new HashMap<String, String>();
        if (attrText == null) return map;
        Matcher m = XML_ATTR_PATTERN.matcher(attrText);
        while (m.find()) {
            String key = m.group(1).toLowerCase(Locale.US);
            String val = m.group(2) != null ? m.group(2) : m.group(3);
            if (val != null) {
                map.put(key, unescapeXml(val).trim());
            }
        }
        return map;
    }

    private static String unescapeXmlOrNull(String s) {
        return s == null ? null : trimToNull(unescapeXml(s));
    }

    static String unescapeXml(String s) {
        if (s == null || s.indexOf('&') < 0) return s;
        StringBuilder out = new StringBuilder(s.length());
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '&') {
                int semi = s.indexOf(';', i + 1);
                if (semi > i + 1 && semi - i <= 12) {
                    String ent = s.substring(i + 1, semi);
                    String repl = decodeXmlEntity(ent);
                    if (repl != null) {
                        out.append(repl);
                        i = semi + 1;
                        continue;
                    }
                }
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static String decodeXmlEntity(String ent) {
        if ("amp".equals(ent)) return "&";
        if ("lt".equals(ent)) return "<";
        if ("gt".equals(ent)) return ">";
        if ("quot".equals(ent)) return "\"";
        if ("apos".equals(ent)) return "'";
        if (ent.startsWith("#x") || ent.startsWith("#X")) {
            try {
                int cp = Integer.parseInt(ent.substring(2), 16);
                if (cp > 0 && cp <= Character.MAX_CODE_POINT) return new String(Character.toChars(cp));
            } catch (NumberFormatException ignored) {}
        } else if (ent.startsWith("#")) {
            try {
                int cp = Integer.parseInt(ent.substring(1), 10);
                if (cp > 0 && cp <= Character.MAX_CODE_POINT) return new String(Character.toChars(cp));
            } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object obj) {
        return (obj instanceof Map) ? (Map<String, Object>) obj : null;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object obj) {
        return (obj instanceof List) ? (List<Object>) obj : null;
    }

    private static String asNonEmptyString(Object obj) {
        if (obj instanceof String) {
            return trimToNull((String) obj);
        }
        return null;
    }

    private static String extractJsonLocation(Object obj) {
        if (obj instanceof String) {
            return trimToNull((String) obj);
        }
        if (obj instanceof List) {
            List<?> list = (List<?>) obj;
            for (Object item : list) {
                if (item instanceof String) {
                    String s = trimToNull((String) item);
                    if (s != null) return s;
                }
            }
        }
        return null;
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.length() > 0 ? t : null;
    }

    private static String stripQuotes(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.length() >= 2) {
            char first = t.charAt(0);
            char last = t.charAt(t.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return t.substring(1, t.length() - 1).trim();
            }
        }
        return t;
    }

    // ---- Path Normalization & Library Matching ----

    static boolean isRemoteStreamUrl(String raw) {
        if (raw == null) return false;
        String lower = stripQuotes(raw).toLowerCase(Locale.US);
        return lower.startsWith("http://")
                || lower.startsWith("https://")
                || lower.startsWith("rtsp://")
                || lower.startsWith("mms://");
    }

    static String normalizePath(String raw) {
        if (raw == null) return null;
        String s = stripQuotes(raw);
        if (s.length() == 0) return null;

        if (s.regionMatches(true, 0, "file://localhost/", 0, 17)) {
            s = "/" + s.substring(17);
            s = percentDecodeUtf8(s);
        } else if (s.regionMatches(true, 0, "file:///", 0, 8)) {
            s = "/" + s.substring(8);
            s = percentDecodeUtf8(s);
        } else if (s.regionMatches(true, 0, "file://", 0, 7)) {
            s = "/" + s.substring(7);
            s = percentDecodeUtf8(s);
        }

        s = s.replace('\\', '/');
        // Strip leading slash before Windows drive like /C:/Music/... -> C:/Music/...
        if (s.length() >= 3 && s.charAt(0) == '/' && Character.isLetter(s.charAt(1)) && s.charAt(2) == ':') {
            s = s.substring(1);
        }

        boolean absolute = s.startsWith("/");
        String[] rawSegs = s.split("/");
        List<String> clean = new ArrayList<String>(rawSegs.length);
        for (String seg : rawSegs) {
            if (seg.length() == 0 || ".".equals(seg)) continue;
            if ("..".equals(seg)) {
                if (!clean.isEmpty() && !"..".equals(clean.get(clean.size() - 1))) {
                    String last = clean.get(clean.size() - 1);
                    if (!(last.length() == 2 && last.charAt(1) == ':')) {
                        clean.remove(clean.size() - 1);
                    }
                } else if (!absolute) {
                    clean.add("..");
                }
            } else {
                clean.add(seg);
            }
        }
        if (clean.isEmpty()) return absolute ? "/" : null;

        StringBuilder sb = new StringBuilder();
        if (absolute) sb.append('/');
        for (int i = 0; i < clean.size(); i++) {
            if (i > 0) sb.append('/');
            sb.append(clean.get(i));
        }
        return sb.toString();
    }

    static String percentDecodeUtf8(String s) {
        if (s == null || s.indexOf('%') < 0) return s;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        StringBuilder out = new StringBuilder(s.length());
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                int hi = Character.digit(s.charAt(i + 1), 16);
                int lo = Character.digit(s.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    buf.write((hi << 4) | lo);
                    i += 3;
                    continue;
                }
            }
            if (buf.size() > 0) {
                out.append(new String(buf.toByteArray(), UTF8));
                buf.reset();
            }
            out.append(c);
            i++;
        }
        if (buf.size() > 0) {
            out.append(new String(buf.toByteArray(), UTF8));
        }
        return out.toString();
    }

    private static List<String> extractParentSegmentsLower(String normalizedPath) {
        if (normalizedPath == null) return Collections.emptyList();
        String[] parts = normalizedPath.split("/");
        List<String> parents = new ArrayList<String>();
        for (int i = 0; i < parts.length - 1; i++) {
            String p = parts[i];
            if (p.length() == 0 || "..".equals(p)) continue;
            if (i == 0 && p.length() == 2 && p.charAt(1) == ':') continue;
            parents.add(p.toLowerCase(Locale.US));
        }
        return parents;
    }

    private static String extractFileNameLower(String normalizedPath) {
        if (normalizedPath == null) return "";
        int slash = normalizedPath.lastIndexOf('/');
        String name = slash >= 0 ? normalizedPath.substring(slash + 1) : normalizedPath;
        return name.toLowerCase(Locale.US);
    }

    private static String stripExtension(String fileName) {
        if (fileName == null) return "";
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    private static String normalizeSearchText(String s) {
        if (s == null) return "";
        String lower = s.toLowerCase(Locale.US);
        StringBuilder sb = new StringBuilder(lower.length());
        boolean lastSpace = true;
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                sb.append(c);
                lastSpace = false;
            } else if (!lastSpace) {
                sb.append(' ');
                lastSpace = true;
            }
        }
        return sb.toString().trim();
    }

    private static final class IndexedTrack {
        final Track track;
        final List<String> parentSegmentsLower;
        final String normTitle;
        final String normArtist;
        final String normAlbum;

        IndexedTrack(Track track, String normalizedPath) {
            this.track = track;
            this.parentSegmentsLower = extractParentSegmentsLower(normalizedPath);
            this.normTitle = normalizeSearchText(track.title);
            this.normArtist = normalizeSearchText(track.artist);
            this.normAlbum = normalizeSearchText(track.album);
        }
    }

    private static final class LibraryIndex {
        final Map<String, Track> exactPaths = new HashMap<String, Track>();
        final Map<String, Track> lowerPaths = new HashMap<String, Track>();
        final Map<String, List<IndexedTrack>> byFileName = new HashMap<String, List<IndexedTrack>>();
        final Map<String, List<IndexedTrack>> byStem = new HashMap<String, List<IndexedTrack>>();
        final Map<String, List<IndexedTrack>> byNormTitle = new HashMap<String, List<IndexedTrack>>();

        LibraryIndex(List<Track> tracks) {
            if (tracks == null) return;
            for (Track t : tracks) {
                if (t == null || t.path == null || t.path.length() == 0) continue;
                String normPath = normalizePath(t.path);
                if (normPath == null) normPath = t.path;
                if (!exactPaths.containsKey(normPath)) exactPaths.put(normPath, t);
                String lowerPath = normPath.toLowerCase(Locale.US);
                if (!lowerPaths.containsKey(lowerPath)) lowerPaths.put(lowerPath, t);

                IndexedTrack it = new IndexedTrack(t, normPath);
                String fnLower = extractFileNameLower(normPath);
                if (fnLower.length() > 0) {
                    addBucket(byFileName, fnLower, it);
                    String stemLower = stripExtension(fnLower);
                    if (stemLower.length() > 0) {
                        addBucket(byStem, stemLower, it);
                    }
                }
                if (it.normTitle.length() > 0) {
                    addBucket(byNormTitle, it.normTitle, it);
                }
            }
        }

        private static void addBucket(Map<String, List<IndexedTrack>> map, String key, IndexedTrack it) {
            List<IndexedTrack> list = map.get(key);
            if (list == null) {
                list = new ArrayList<IndexedTrack>(2);
                map.put(key, list);
            }
            list.add(it);
        }

        Track match(Entry entry) {
            if (entry == null) return null;
            String rawPath = entry.rawPath;
            if (rawPath != null && isRemoteStreamUrl(rawPath)) {
                return null;
            }

            String normEntryPath = normalizePath(rawPath);
            List<String> entryParents = Collections.emptyList();
            String entryStemLower = "";

            if (normEntryPath != null) {
                // Tier 1: exact or case-insensitive full normalized path
                Track t = exactPaths.get(normEntryPath);
                if (t != null) return t;
                t = lowerPaths.get(normEntryPath.toLowerCase(Locale.US));
                if (t != null) return t;

                entryParents = extractParentSegmentsLower(normEntryPath);
                String entryFileLower = extractFileNameLower(normEntryPath);
                entryStemLower = stripExtension(entryFileLower);

                // Tier 2: exact filename match
                if (entryFileLower.length() > 0) {
                    List<IndexedTrack> fileMatches = byFileName.get(entryFileLower);
                    if (fileMatches != null && !fileMatches.isEmpty()) {
                        return pickBestCandidate(fileMatches, entryParents, entry.artistHint, entry.albumHint);
                    }
                }

                // Tier 3: filename stem match ignoring extension
                if (entryStemLower.length() > 0) {
                    List<IndexedTrack> stemMatches = byStem.get(entryStemLower);
                    if (stemMatches != null && !stemMatches.isEmpty()) {
                        return pickBestCandidate(stemMatches, entryParents, entry.artistHint, entry.albumHint);
                    }
                }
            }

            // Tier 4: metadata / normalized title matching
            return matchByMetadata(entry, entryStemLower, entryParents);
        }

        private Track pickBestCandidate(
                List<IndexedTrack> candidates,
                List<String> entryParents,
                String artistHint,
                String albumHint) {
            if (candidates.size() == 1) return candidates.get(0).track;

            String normArtist = normalizeSearchText(artistHint);
            String normAlbum = normalizeSearchText(albumHint);

            IndexedTrack best = candidates.get(0);
            int bestScore = -1;
            for (IndexedTrack cand : candidates) {
                int score = trailingParentMatchCount(entryParents, cand.parentSegmentsLower) * 10;
                if (normArtist.length() > 0 && artistMatches(normArtist, cand.normArtist)) {
                    score += 5;
                }
                if (normAlbum.length() > 0 && cand.normAlbum.equals(normAlbum)) {
                    score += 4;
                }
                if (score > bestScore) {
                    bestScore = score;
                    best = cand;
                }
            }
            return best.track;
        }

        private Track matchByMetadata(Entry entry, String entryStemLower, List<String> entryParents) {
            List<String[]> pairs = new ArrayList<String[]>(4);
            if (entry.titleHint != null && entry.titleHint.length() > 0) {
                pairs.add(new String[]{entry.artistHint, entry.titleHint});
                if (entry.artistHint != null && entry.artistHint.length() > 0) {
                    // Fallback in case line was "Title - Artist"
                    pairs.add(new String[]{entry.titleHint, entry.artistHint});
                }
            }
            if (entryStemLower.length() > 0) {
                String stripped = LEADING_TRACK_NUM.matcher(entryStemLower).replaceFirst("").trim();
                String[] split = splitArtistTitle(stripped);
                if (split != null) {
                    pairs.add(new String[]{split[0], split[1]});
                }
                if (stripped.length() > 0) {
                    String folderArtist = entryParents.size() >= 2 ? entryParents.get(entryParents.size() - 2) : null;
                    pairs.add(new String[]{entry.artistHint != null ? entry.artistHint : folderArtist, stripped});
                }
            }

            String folderAlbum = !entryParents.isEmpty() ? entryParents.get(entryParents.size() - 1) : null;
            String effectiveAlbum = entry.albumHint != null ? entry.albumHint : folderAlbum;
            String normAlbum = normalizeSearchText(effectiveAlbum);

            for (String[] pair : pairs) {
                String normTitle = normalizeSearchText(pair[1]);
                if (normTitle.length() == 0) continue;
                List<IndexedTrack> cands = byNormTitle.get(normTitle);
                if (cands == null || cands.isEmpty()) continue;

                String normArtist = normalizeSearchText(pair[0]);
                if (normArtist.length() > 0) {
                    List<IndexedTrack> artistMatched = new ArrayList<IndexedTrack>();
                    for (IndexedTrack cand : cands) {
                        if (artistMatches(normArtist, cand.normArtist)) {
                            artistMatched.add(cand);
                        }
                    }
                    if (!artistMatched.isEmpty()) {
                        return pickBestCandidate(artistMatched, entryParents, pair[0], effectiveAlbum);
                    }
                    // If explicit artist hint was provided and contradicted all candidates, continue trying other pairs
                    continue;
                }

                if (normAlbum.length() > 0) {
                    List<IndexedTrack> albumMatched = new ArrayList<IndexedTrack>();
                    for (IndexedTrack cand : cands) {
                        if (cand.normAlbum.equals(normAlbum)) {
                            albumMatched.add(cand);
                        }
                    }
                    if (!albumMatched.isEmpty()) {
                        return pickBestCandidate(albumMatched, entryParents, null, effectiveAlbum);
                    }
                }

                if (cands.size() == 1) {
                    return cands.get(0).track;
                }
            }
            return null;
        }

        private static int trailingParentMatchCount(List<String> a, List<String> b) {
            int i = a.size() - 1;
            int j = b.size() - 1;
            int matches = 0;
            while (i >= 0 && j >= 0) {
                if (!a.get(i).equals(b.get(j))) break;
                matches++;
                i--;
                j--;
            }
            return matches;
        }

        private static boolean artistMatches(String hintNorm, String trackArtistNorm) {
            if (hintNorm.length() == 0 || trackArtistNorm.length() == 0) return false;
            return trackArtistNorm.equals(hintNorm)
                    || trackArtistNorm.contains(hintNorm)
                    || hintNorm.contains(trackArtistNorm);
        }
    }

    /**
     * Minimal pure-Java JSON parser supporting objects, arrays, strings, numbers, booleans, and null
     * without relying on Android's org.json stubs (so JVM unit tests run cleanly).
     */
    private static final class MiniJsonParser {
        private final String s;
        private int pos = 0;

        MiniJsonParser(String s) {
            this.s = s != null ? s : "";
        }

        Object parseValue() {
            skipWs();
            if (pos >= s.length()) return null;
            char c = s.charAt(pos);
            if (c == '{') return parseObject();
            if (c == '[') return parseArray();
            if (c == '"') return parseString();
            if (c == 't' && s.startsWith("true", pos)) { pos += 4; return Boolean.TRUE; }
            if (c == 'f' && s.startsWith("false", pos)) { pos += 5; return Boolean.FALSE; }
            if (c == 'n' && s.startsWith("null", pos)) { pos += 4; return null; }
            return parsePrimitiveToken();
        }

        private Map<String, Object> parseObject() {
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            pos++; // '{'
            skipWs();
            if (pos < s.length() && s.charAt(pos) == '}') {
                pos++;
                return map;
            }
            while (pos < s.length()) {
                skipWs();
                if (pos >= s.length() || s.charAt(pos) != '"') break;
                String key = parseString();
                skipWs();
                if (pos >= s.length() || s.charAt(pos) != ':') break;
                pos++;
                Object val = parseValue();
                map.put(key, val);
                skipWs();
                if (pos < s.length() && s.charAt(pos) == ',') {
                    pos++;
                } else if (pos < s.length() && s.charAt(pos) == '}') {
                    pos++;
                    break;
                } else {
                    break;
                }
            }
            return map;
        }

        private List<Object> parseArray() {
            List<Object> list = new ArrayList<Object>();
            pos++; // '['
            skipWs();
            if (pos < s.length() && s.charAt(pos) == ']') {
                pos++;
                return list;
            }
            while (pos < s.length()) {
                list.add(parseValue());
                skipWs();
                if (pos < s.length() && s.charAt(pos) == ',') {
                    pos++;
                } else if (pos < s.length() && s.charAt(pos) == ']') {
                    pos++;
                    break;
                } else {
                    break;
                }
            }
            return list;
        }

        private String parseString() {
            pos++; // '"'
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\' && pos < s.length()) {
                    char esc = s.charAt(pos++);
                    if (esc == '"' || esc == '\\' || esc == '/') sb.append(esc);
                    else if (esc == 'b') sb.append('\b');
                    else if (esc == 'f') sb.append('\f');
                    else if (esc == 'n') sb.append('\n');
                    else if (esc == 'r') sb.append('\r');
                    else if (esc == 't') sb.append('\t');
                    else if (esc == 'u' && pos + 4 <= s.length()) {
                        try {
                            sb.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                            pos += 4;
                        } catch (NumberFormatException ignored) {}
                    } else {
                        sb.append(esc);
                    }
                } else {
                    sb.append(c);
                }
            }
            return sb.toString();
        }

        private String parsePrimitiveToken() {
            int start = pos;
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == ',' || c == '}' || c == ']' || Character.isWhitespace(c)) break;
                pos++;
            }
            return s.substring(start, pos);
        }

        private void skipWs() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) {
                pos++;
            }
        }
    }
}
