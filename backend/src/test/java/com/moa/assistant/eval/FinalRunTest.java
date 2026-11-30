package com.moa.assistant.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** holdout 최종 측정 "한 번만"을 코드가 지키는지 (실제 holdout 파일은 열지 않음 — 이름만 씀) */
class FinalRunTest {

    @TempDir
    Path reports;

    final Path holdout = Path.of("eval/holdout.csv");
    final Path tuning = Path.of("eval/questions.csv");

    @Test
    void tuningRunsKeepTheOldReportName() {
        assertThat(FinalRun.reportPath(reports, "answer", false, tuning).getFileName().toString())
                .startsWith("answer-").endsWith(".md");
    }

    @Test
    void finalRunWritesFinalReportOnce() throws Exception {
        Path out = FinalRun.reportPath(reports, "answer", true, holdout);
        assertThat(out.getFileName().toString()).startsWith("final-answer-");
        Files.writeString(out, "done");

        assertThatThrownBy(() -> FinalRun.reportPath(reports, "answer", true, holdout))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("이미");
        // 다른 종류(search)는 아직 안 했으면 돌 수 있음
        assertThat(FinalRun.reportPath(reports, "search", true, holdout).getFileName().toString())
                .startsWith("final-search-");
    }

    @Test
    void finalModeRefusesTheTuningSet() {
        assertThatThrownBy(() -> FinalRun.reportPath(reports, "answer", true, tuning))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("holdout");
    }

    @Test
    void holdoutIsStillRefusedOutsideFinalMode() {
        assertThatThrownBy(() -> EvalQuestion.read(holdout, false)).isInstanceOf(IllegalStateException.class);
    }
}
