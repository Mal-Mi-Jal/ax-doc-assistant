package com.moa.assistant.ingest;

import java.time.LocalDate;

/**
 * data/docs/&lt;폴더&gt;/&lt;id&gt;.md 한 개를 읽은 결과. 앞머리(front matter) 값 + 본문.
 *
 * @param dept        PUBLIC 문서면 null
 * @param sourcePath  저장소 기준 경로 (data/docs/public/pub-leave.md)
 * @param contentHash 파일 전체(앞머리 포함)의 SHA-256. 권한(visibility/dept)만 바뀌어도 다시 넣게 하려고 앞머리까지 포함
 */
public record MarkdownDocument(
        String id,
        String title,
        String visibility,
        String dept,
        int version,
        LocalDate updated,
        String status,
        String body,
        String sourcePath,
        String contentHash) {
}
