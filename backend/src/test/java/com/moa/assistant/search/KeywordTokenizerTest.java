package com.moa.assistant.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class KeywordTokenizerTest {

    @Test
    void hangulIsSplitIntoOverlappingBigrams() {
        assertThat(KeywordTokenizer.tokenize("연차는")).containsExactly("연차", "차는");
        // "반반차"에는 "반차"도 들어 있음 → 비슷한 말 함정은 키워드만으로 못 가르고, 벡터·LLM이 같이 봐야 함
        assertThat(KeywordTokenizer.tokenize("반반차")).containsExactly("반반", "반차");
        assertThat(KeywordTokenizer.tokenize("등")).containsExactly("등");
    }

    @Test
    void codesAndAbbreviationsStayWhole() {
        assertThat(KeywordTokenizer.tokenize("RO-TEMP 권한")).contains("ro-temp", "ro", "temp", "권한");
        assertThat(KeywordTokenizer.tokenize("MOA-POS-S2 정가")).contains("moa-pos-s2", "s2");
        assertThat(KeywordTokenizer.tokenize("VPN으로 접속")).contains("vpn", "으로", "접속");
    }

    @Test
    void articleNumberIsOneToken() {
        assertThat(KeywordTokenizer.tokenize("휴가 규정 제3조 알려 줘")).contains("제3조", "휴가", "규정");
        assertThat(KeywordTokenizer.tokenize("제 12 조")).contains("제12조");
    }

    @Test
    void tokensAreSafeForPostgresArrayLiteral() {
        String nasty = "'); DROP TABLE chunks; -- {\"a\",b} 연차";
        assertThat(KeywordTokenizer.tokenize(nasty)).allSatisfy(t -> assertThat(t).matches("[가-힣a-z0-9-]+"));
        assertThat(KeywordTokenizer.toPgArray(KeywordTokenizer.tokenize("연차 VPN"))).isEqualTo("{\"vpn\",\"연차\"}");  // 영문·코드 토큰을 먼저 넣음
    }

    @Test
    void nullWordStaysAStringNotSqlNull() {
        // 따옴표 없는 {null}은 Postgres에서 SQL NULL → 검색에서 사라짐. 따옴표로 감싸야 문자열 'null'
        assertThat(KeywordTokenizer.toPgArray(List.of("null", "dept"))).isEqualTo("{\"null\",\"dept\"}");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> KeywordTokenizer.toPgArray(List.of("a\",b")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
