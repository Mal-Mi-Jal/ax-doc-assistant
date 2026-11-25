package com.moa.assistant.answer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class CitationVerifierTest {

    static final List<String> EXCERPTS = List.of(
            "휴가 규정 > 제3조 (신청 시기)\n연차는 사용일 3영업일 전까지 신청한다. 부득이한 경우 당일 오전 10시까지 알린다.",
            "출장 규정 > 제4조 (숙박비)\n숙박비는 1박 8만 원까지 실비로 지급한다.",
            "영업 목표 > 1. 4분기 매출 목표\n총 매출 목표는 4억 8,000만 원이다.");

    @Test
    void acceptsAnswerWhoseNumbersAreInCitedExcerpt() {
        var r = CitationVerifier.verify("연차는 3영업일 전까지 신청해야 해요 [1]. 급하면 당일 오전 10시까지 알리면 돼요 [1].", EXCERPTS);
        assertThat(r.ok()).isTrue();
        assertThat(r.cited()).containsExactly(1);
    }

    @Test
    void rejectsAnswerWithoutCitation() {
        assertThat(CitationVerifier.verify("3영업일 전까지 신청하세요.", EXCERPTS).reason()).contains("출처 번호가 없음");
    }

    @Test
    void rejectsCitationNumberThatWasNotGiven() {
        assertThat(CitationVerifier.verify("3영업일 전이에요 [7].", EXCERPTS).reason()).contains("[7]");
    }

    @Test
    void rejectsNumberThatIsNotInTheCitedExcerpt() {
        // 숫자는 [2]에 있지만 [1]을 인용 → 인용한 자료 기준으로 검사하므로 걸림
        assertThat(CitationVerifier.verify("숙박비는 1박 8만 원이에요 [1].", EXCERPTS).ok()).isFalse();
        // 지어낸 숫자
        assertThat(CitationVerifier.verify("숙박비는 1박 10만 원이에요 [2].", EXCERPTS).reason()).contains("'10'");
    }

    @Test
    void substringOfAnotherNumberDoesNotCount() {
        // 자료에 "8"은 "8만"·"8,000"으로만 있음. 답의 "80"이 "8000" 안에 글자로 들어 있어도 같은 숫자가 아님
        assertThat(CitationVerifier.verify("목표는 80억이에요 [3].", EXCERPTS).ok()).isFalse();
    }

    @Test
    void digitsInsideCodesDoNotCountAsQuantities() {
        // 5일차 평가에서 실제로 나온 구멍: 자료의 "5xx 에러율"의 5 때문에 지어낸 "5분"이 통과했음
        List<String> deploy = List.of("배포 절차 > 4. 롤백 기준\n5xx 에러율이 1%를 초과하거나 10분 이내에 원인을 파악하지 못하면 롤백한다.");
        assertThat(CitationVerifier.verify("5분 안에 못 찾으면 롤백해요 [1].", deploy).ok()).isFalse();
        assertThat(CitationVerifier.verify("10분 안에 못 찾으면 롤백해요 [1].", deploy).ok()).isTrue();
        // 답에 나온 코드 속 숫자(P1, S2)는 검사하지 않음
        assertThat(CitationVerifier.verify("P1 장애 기준은 10분이에요 [1].", deploy).ok()).isTrue();
    }

    @Test
    void commaGroupedNumbersAndListMarkersAreNormalized() {
        var r = CitationVerifier.verify("4분기 목표는 4억 8000만 원이에요 [2, 3].", EXCERPTS);
        assertThat(r.ok()).isTrue();
        assertThat(r.normalizedAnswer()).endsWith("[2][3].");
        assertThat(r.cited()).containsExactly(2, 3);
    }
}
