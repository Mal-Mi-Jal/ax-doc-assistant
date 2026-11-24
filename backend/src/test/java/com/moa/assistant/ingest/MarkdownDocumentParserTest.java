package com.moa.assistant.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/** 순수 단위 테스트 (Spring·Docker 없음). 실제 가상 문서(data/docs)를 읽는다. */
class MarkdownDocumentParserTest {

    static final Path REPO = Path.of("..").toAbsolutePath().normalize();  // gradle test는 backend 폴더에서 실행
    static final Path DOCS = REPO.resolve("data/docs");

    @Test
    void parsesFrontMatterAndSectionsOfLeaveRule() {
        MarkdownDocument doc = MarkdownDocumentParser.parse(REPO, DOCS.resolve("public/pub-leave.md"));

        assertThat(doc.id()).isEqualTo("pub-leave");
        assertThat(doc.title()).isEqualTo("휴가 규정");
        assertThat(doc.visibility()).isEqualTo("PUBLIC");
        assertThat(doc.dept()).isNull();                       // 앞머리 "dept: null" → 자바 null
        assertThat(doc.status()).isEqualTo("active");
        assertThat(doc.sourcePath()).isEqualTo("data/docs/public/pub-leave.md");
        assertThat(doc.contentHash()).hasSize(64);

        List<DocumentChunk> chunks = MarkdownDocumentParser.chunk(doc);
        assertThat(chunks).extracting(DocumentChunk::section)
                .startsWith("제1조 (목적)", "제2조 (연차 일수)", "제3조 (신청 시기)")
                .doesNotContain("개요");                      // "# 휴가 규정" 제목 줄만 있으면 개요 조각 없음
        DocumentChunk article3 = chunks.get(2);
        assertThat(article3.index()).isEqualTo(2);
        assertThat(article3.content()).contains("3영업일 전").doesNotContain("## ");
        assertThat(article3.embeddingText(doc.title())).startsWith("휴가 규정 > 제3조 (신청 시기)\n");
    }

    @Test
    void retiredDocumentKeepsNoticeAsOverviewChunk() {
        MarkdownDocument doc = MarkdownDocumentParser.parse(REPO, DOCS.resolve("public/pub-remote-2025.md"));

        assertThat(doc.status()).isEqualTo("retired");
        DocumentChunk first = MarkdownDocumentParser.chunk(doc).get(0);
        assertThat(first.section()).isEqualTo("개요");
        assertThat(first.content()).contains("폐지");          // "이 규정은 … 폐지되었다" 안내가 검색될 수 있게
    }

    @Test
    void deptDocumentHasDept() {
        MarkdownDocument doc = MarkdownDocumentParser.parse(REPO, DOCS.resolve("sales/sales-travel-special.md"));
        assertThat(doc.visibility()).isEqualTo("DEPT");
        assertThat(doc.dept()).isEqualTo("SALES");
    }

    @Test
    void allFortyDocumentsParseIntoNonEmptyChunks() throws IOException {
        List<Path> files;
        try (Stream<Path> s = Files.walk(DOCS, 2)) {
            files = s.filter(p -> p.toString().endsWith(".md")).toList();
        }
        assertThat(files).hasSize(40);
        for (Path f : files) {
            MarkdownDocument doc = MarkdownDocumentParser.parse(REPO, f);
            List<DocumentChunk> chunks = MarkdownDocumentParser.chunk(doc);
            assertThat(chunks).as(doc.id()).hasSizeGreaterThanOrEqualTo(2);
            assertThat(chunks).as(doc.id()).allSatisfy(c -> {
                assertThat(c.content()).isNotBlank();
                assertThat(c.content().length()).isLessThanOrEqualTo(MarkdownDocumentParser.MAX_CHUNK_CHARS);
            });
            assertThat(doc.visibility().equals("PUBLIC") == (doc.dept() == null)).as(doc.id()).isTrue();
        }
    }

    @Test
    void folderAndPermissionMustMatch() throws IOException {
        Path tmp = Files.createTempDirectory("perm");
        Files.createDirectories(tmp.resolve("hr"));
        String publicDoc = Files.readString(DOCS.resolve("public/pub-leave.md"));
        Path wrong = Files.writeString(tmp.resolve("hr/pub-leave.md"), publicDoc);  // hr 폴더인데 PUBLIC
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> MarkdownDocumentParser.parse(tmp, wrong))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("폴더(hr)와 권한");

        Files.createDirectories(tmp.resolve("misc"));
        Path unknown = Files.writeString(tmp.resolve("misc/x.md"), publicDoc);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> MarkdownDocumentParser.parse(tmp, unknown))
                .hasMessageContaining("모르는 폴더");
    }

    @Test
    void hashInsideValueIsKeptButTrailingCommentIsRemoved() throws IOException {
        Path tmp = Files.createTempDirectory("hash");
        Files.createDirectories(tmp.resolve("public"));
        String doc = Files.readString(DOCS.resolve("public/pub-leave.md")).replace("\r\n", "\n")
                .replace("title: 휴가 규정", "title: C# 휴가 규정   # 이건 주석");
        Path f = Files.writeString(tmp.resolve("public/pub-leave.md"), doc);
        assertThat(MarkdownDocumentParser.parse(tmp, f).title()).isEqualTo("C# 휴가 규정");
    }

    @Test
    void crlfLineEndingsGiveSameHash() throws IOException {
        // Windows에서 git이 줄바꿈을 CRLF로 바꿔도 같은 문서로 봐야 다시 임베딩하지 않음
        Path tmp = Files.createTempDirectory("crlf");
        Files.createDirectories(tmp.resolve("public"));  // 폴더와 권한을 맞춰야 읽힘
        String lf = Files.readString(DOCS.resolve("public/pub-leave.md")).replace("\r\n", "\n");
        Path a = Files.writeString(tmp.resolve("public/a.md"), lf);
        Path b = Files.writeString(tmp.resolve("public/b.md"), lf.replace("\n", "\r\n"));
        assertThat(MarkdownDocumentParser.parse(tmp, a).contentHash())
                .isEqualTo(MarkdownDocumentParser.parse(tmp, b).contentHash());
    }
}
