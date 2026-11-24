package com.moa.assistant.ingest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 가상 문서 md 파일 → {@link MarkdownDocument}, 그리고 절 단위 {@link DocumentChunk} 목록.
 * 형식은 docs/orca-run.md 3-2 (앞머리 + "## 제N조 (제목)" 또는 "## N. 제목"). tools/check_data.py가 같은 형식을 검사한다.
 */
public final class MarkdownDocumentParser {

    /** 절 하나가 이보다 길면 빈 줄 기준으로 나눈다 (지금 문서들은 모두 이보다 짧음). */
    static final int MAX_CHUNK_CHARS = 1200;

    private static final Pattern SECTION_HEADING = Pattern.compile("^## (.+)$", Pattern.MULTILINE);

    private MarkdownDocumentParser() {
    }

    public static MarkdownDocument parse(Path repoRoot, Path file) {
        String raw;
        try {
            raw = Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (!raw.startsWith("---\n")) {
            throw new IllegalArgumentException("앞머리(---)가 없음: " + file);
        }
        int end = raw.indexOf("\n---\n", 4);
        if (end < 0) {
            throw new IllegalArgumentException("앞머리가 닫히지 않음: " + file);
        }
        Map<String, String> meta = parseFrontMatter(raw.substring(4, end));
        String body = raw.substring(end + 5);

        String dept = meta.get("dept");
        dept = dept == null || dept.equals("null") ? null : dept;
        String visibility = require(meta, "visibility", file);
        checkFolderMatchesPermission(file, visibility, dept);
        return new MarkdownDocument(
                require(meta, "id", file),
                require(meta, "title", file),
                visibility,
                dept,
                Integer.parseInt(require(meta, "version", file)),
                LocalDate.parse(require(meta, "updated", file)),
                require(meta, "status", file),
                body,
                repoRoot.relativize(file).toString().replace('\\', '/'),
                sha256(raw));
    }

    /** "## " 제목마다 조각 하나. 첫 "## " 앞에 글(제목 "# ..." 줄 제외)이 있으면 "개요" 조각으로. */
    public static List<DocumentChunk> chunk(MarkdownDocument doc) {
        List<String[]> sections = new ArrayList<>();  // [절 제목, 본문]
        Matcher m = SECTION_HEADING.matcher(doc.body());
        int prevEnd = 0;
        String prevTitle = null;
        while (m.find()) {
            addSection(sections, prevTitle, doc.body().substring(prevEnd, m.start()));
            prevTitle = m.group(1).trim();
            prevEnd = m.end();
        }
        addSection(sections, prevTitle, doc.body().substring(prevEnd));

        List<DocumentChunk> chunks = new ArrayList<>();
        for (String[] s : sections) {
            List<String> parts = splitLong(s[1]);
            for (int i = 0; i < parts.size(); i++) {
                String section = i == 0 ? s[0] : s[0] + " (계속)";
                chunks.add(new DocumentChunk(chunks.size(), section, parts.get(i)));
            }
        }
        return chunks;
    }

    private static void addSection(List<String[]> sections, String title, String text) {
        String content = text.strip();
        if (title == null) {
            // 첫 절 앞: "# 문서 제목" 줄은 빼고, 남는 글이 있으면 개요로 (예: 폐지 안내 인용문)
            content = content.replaceFirst("^# .*(\n|$)", "").strip();
            if (content.isEmpty()) {
                return;
            }
            title = "개요";
        }
        if (!content.isEmpty()) {
            sections.add(new String[] {title, content});
        }
    }

    private static List<String> splitLong(String content) {
        if (content.length() <= MAX_CHUNK_CHARS) {
            return List.of(content);
        }
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String paragraph : content.split("\n\\s*\n")) {
            if (!current.isEmpty() && current.length() + paragraph.length() + 2 > MAX_CHUNK_CHARS) {
                parts.add(current.toString().strip());
                current.setLength(0);
            }
            current.append(paragraph).append("\n\n");
        }
        if (!current.isEmpty()) {
            parts.add(current.toString().strip());
        }
        return parts;
    }

    /** 폴더 → 있어야 할 권한. 폴더와 앞머리가 다르면 거부 (hr/ 문서에 실수로 PUBLIC을 적으면 전사에 노출되므로) */
    private static final Map<String, String> FOLDER_DEPT = Map.of(
            "public", "PUBLIC", "hr", "HR", "dev", "DEV", "sales", "SALES", "fin", "FIN");

    private static void checkFolderMatchesPermission(Path file, String visibility, String dept) {
        String folder = file.getParent() == null ? "" : file.getParent().getFileName().toString();
        String expected = FOLDER_DEPT.get(folder);
        if (expected == null) {
            throw new IllegalArgumentException("모르는 폴더 '" + folder + "' (public/hr/dev/sales/fin만): " + file);
        }
        boolean ok = expected.equals("PUBLIC")
                ? "PUBLIC".equals(visibility) && dept == null
                : "DEPT".equals(visibility) && expected.equals(dept);
        if (!ok) {
            throw new IllegalArgumentException("폴더(" + folder + ")와 권한(visibility=" + visibility + ", dept=" + dept
                    + ")이 맞지 않음 — 권한 오기입은 유출이므로 넣지 않음: " + file);
        }
    }

    /** 줄 끝 주석: 공백 뒤의 # 부터 (id: pub-leave   # 설명). "C# 규칙", "이슈#12"처럼 값 안의 #는 남긴다 */
    private static final Pattern TRAILING_COMMENT = Pattern.compile("\\s+#.*$");

    private static Map<String, String> parseFrontMatter(String head) {
        Map<String, String> meta = new LinkedHashMap<>();
        for (String line : head.split("\n")) {
            int colon = line.indexOf(':');
            if (colon < 0) {
                continue;
            }
            String value = TRAILING_COMMENT.matcher(line.substring(colon + 1)).replaceFirst("");
            meta.put(line.substring(0, colon).trim(), value.trim());
        }
        return meta;
    }

    private static String require(Map<String, String> meta, String key, Path file) {
        String v = meta.get(key);
        if (v == null || v.isEmpty()) {
            throw new IllegalArgumentException("앞머리 '" + key + "' 칸이 없음: " + file);
        }
        return v;
    }

    private static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
