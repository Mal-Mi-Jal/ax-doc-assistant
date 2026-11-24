package com.moa.assistant.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

class EvalQuestionTest {

    static final Path EVAL = Path.of("..", "eval").toAbsolutePath().normalize();

    @Test
    void readsTuningSetWithQuotedFields() {
        List<EvalQuestion> qs = EvalQuestion.read(EVAL.resolve("questions.csv"), false);
        assertThat(qs).hasSize(70);
        assertThat(qs).allSatisfy(q -> assertThat(q.askerDept()).isIn("HR", "DEV", "SALES", "FIN"));
        assertThat(qs).filteredOn(q -> q.type().equals("multi")).allSatisfy(q -> assertThat(q.expectedDocIds()).hasSizeGreaterThanOrEqualTo(2));
    }

    @Test
    void parsesQuotesAndEscapedQuotes() {
        assertThat(EvalQuestion.parseCsvLine("a,\"b, c\",\"say \"\"hi\"\"\",,e"))
                .containsExactly("a", "b, c", "say \"hi\"", "", "e");
    }

    @Test
    void refusesHoldoutUntilFinalMeasurement() {
        // 파일을 열기 전에 이름으로 막는다 (내용을 읽지 않음)
        assertThatThrownBy(() -> EvalQuestion.read(EVAL.resolve("holdout.csv"), false))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("11일차");
    }
}
