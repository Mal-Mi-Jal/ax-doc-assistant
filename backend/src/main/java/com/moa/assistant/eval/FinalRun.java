package com.moa.assistant.eval;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.stream.Stream;

/**
 * 확인용 평가셋(holdout) 최종 측정은 <b>한 번만</b> (CLAUDE.md 2장 4). 사람의 기억 대신 코드가 지킨다.
 * <ul>
 *   <li>final 모드는 holdout 파일만 받는다 (튜닝용으로 final 보고서를 만드는 실수 방지)</li>
 *   <li>보고서 이름은 {@code final-<kind>-<날짜>.md}. 같은 종류의 final 보고서가 이미 있으면 <b>돌리기 전에</b> 멈춘다</li>
 * </ul>
 * 일부러 다시 재려면 보고서를 지워야 하고, 그 흔적은 git에 남는다.
 */
final class FinalRun {

    private FinalRun() {
    }

    /** 돌리기 전에 부름. 보고서를 쓸 경로를 돌려준다 */
    static Path reportPath(Path reportDir, String kind, boolean finalRun, Path questionsCsv) {
        if (!finalRun) {
            return reportDir.resolve(kind + "-" + LocalDate.now() + ".md");
        }
        if (!questionsCsv.getFileName().toString().contains("holdout")) {
            throw new IllegalStateException("final 모드는 holdout.csv로만 돌립니다: " + questionsCsv);
        }
        if (Files.isDirectory(reportDir)) {
            try (Stream<Path> files = Files.list(reportDir)) {
                Path done = files.filter(p -> p.getFileName().toString().startsWith("final-" + kind + "-"))
                        .findFirst().orElse(null);
                if (done != null) {
                    throw new IllegalStateException("holdout 최종 측정은 이미 했습니다 (한 번만): " + done.getFileName());
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return reportDir.resolve("final-" + kind + "-" + LocalDate.now() + ".md");
    }

    /** 보고서 머리의 평가셋 설명 */
    static String setLabel(boolean finalRun, int size) {
        return finalRun
                ? "`eval/holdout.csv` (확인용, **최종 측정 1회** — 이 결과로 다시 고치지 않음) " + size + "개"
                : "`eval/questions.csv` (튜닝용) " + size + "개. holdout은 열지 않음";
    }
}
