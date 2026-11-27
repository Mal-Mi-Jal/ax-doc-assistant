package com.moa.assistant.answer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 9일차: 부분 답 처리. 실제 평가에서 나온 답 모양 그대로 */
class KeepAnsweredSentencesTest {

    @Test
    void keepsTheAnsweredPartAndDropsTheUnknownPart() {  // c017
        String raw = "운영 DB 데이터를 수정해야 하므로 `RW-EMERG` 권한을 받으셔야 합니다 [2]. 그러나 핫픽스 리뷰는 명시되어 있지 않아 [모름] [2].";
        assertThat(AnswerService.keepAnsweredSentences(raw)).isEqualTo("운영 DB 데이터를 수정해야 하므로 `RW-EMERG` 권한을 받으셔야 합니다 [2].");
    }

    @Test
    void sayingItIsNotInTheDocumentsIsNotAnAnswer() {  // g046: "[모름]"만 지우면 "자료에 없어요 [1]"이 답으로 나가던 부작용
        assertThat(AnswerService.keepAnsweredSentences("퇴사한 직원의 인사 기록은 자료에서 직접적으로 언급되어 있지 않습니다. 따라서 [모름] [1]")).isEmpty();
        assertThat(AnswerService.keepAnsweredSentences("[모름]")).isEmpty();
        assertThat(AnswerService.keepAnsweredSentences("모름 [1][4].")).isEmpty();
    }

    @Test
    void citationAfterThePeriodStaysWithItsSentence() {
        // 평가에서 실제로 겪음: "…유효합니다. [1]"을 마침표에서 나눠 [1]을 버렸더니 멀쩡한 답 8개가 "출처 번호 없음"으로 BLOCKED
        assertThat(AnswerService.keepAnsweredSentences("견적서는 발행일로부터 14일 동안 유효합니다. [1]"))
                .isEqualTo("견적서는 발행일로부터 14일 동안 유효합니다. [1]");
        assertThat(AnswerService.keepAnsweredSentences("1박 최대 12만 원까지 지원됩니다. [2] 다만 숙소는 자료에 없어요. [2]"))
                .isEqualTo("1박 최대 12만 원까지 지원됩니다. [2]");
    }

    @Test
    void normalAnswerIsKeptAndUncitedTextAloneIsNot() {
        assertThat(AnswerService.keepAnsweredSentences("연차는 3영업일 전까지 신청해요 [1]. 급하면 당일 오전 10시까지 알려요 [1]."))
                .isEqualTo("연차는 3영업일 전까지 신청해요 [1]. 급하면 당일 오전 10시까지 알려요 [1].");
        // 출처 없이 단정하는 답은 "모른다"가 아님 → 그대로 넘겨 출처 검사에서 BLOCKED
        assertThat(AnswerService.keepAnsweredSentences("연차는 3영업일 전까지 신청해요.")).isEqualTo("연차는 3영업일 전까지 신청해요.");
    }
}
