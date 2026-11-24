package com.moa.assistant.ingest;

/**
 * 검색 단위 조각. 문서의 번호 붙은 절(## 제N조 / ## N.) 하나 = 조각 하나.
 *
 * @param index   문서 안 순서 (0부터)
 * @param section 출처 표시용 절 제목 ("제3조 (신청 시기)"). 첫 절 앞의 글은 "개요"
 * @param content 절 본문 (제목 줄 제외)
 */
public record DocumentChunk(int index, String section, String content) {

    /** 임베딩할 글: 문서 제목과 절 제목을 앞에 붙여서 "어느 규정의 어느 조항인지"까지 뜻에 담는다. */
    public String embeddingText(String title) {
        return title + " > " + section + "\n" + content;
    }
}
