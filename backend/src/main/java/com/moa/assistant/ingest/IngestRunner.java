package com.moa.assistant.ingest;

import java.nio.file.Path;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.moa.assistant.config.OllamaModelUnloader;

/**
 * 앱을 "문서 넣기 한 번 하고 끝"으로 실행할 때만 켜짐.
 * 실행: backend 폴더에서 {@code ./gradlew ingest} (build.gradle의 ingest 작업이 app.ingest.run=true, 웹 서버 없이 실행)
 */
@Component
@ConditionalOnProperty(name = "app.ingest.run", havingValue = "true")
class IngestRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(IngestRunner.class);

    private final IngestService ingestService;
    private final OllamaModelUnloader unloader;
    private final Path docsDir;
    private final Path repoRoot;

    IngestRunner(IngestService ingestService, OllamaModelUnloader unloader,
                 @Value("${app.ingest.docs-dir}") String docsDir,
                 @Value("${app.ingest.repo-root}") String repoRoot) {
        this.ingestService = ingestService;
        this.unloader = unloader;
        this.docsDir = Path.of(docsDir).toAbsolutePath().normalize();
        // source_path를 "data/docs/public/pub-leave.md"처럼 저장소 기준으로 적기 위한 기준 폴더.
        // 경로 깊이를 짐작(getParent 두 번)하지 않고 설정으로 받음 (Gemini 검토: DOCS_DIR=/docs면 null)
        this.repoRoot = Path.of(repoRoot).toAbsolutePath().normalize();
    }

    @Override
    public void run(ApplicationArguments args) {
        long start = System.currentTimeMillis();
        try {
            IngestService.IngestReport r = ingestService.ingestAll(docsDir, repoRoot);
            log.info("ingest 끝: 추가 {} / 갱신 {} / 그대로 {} / 경로만 {} / 삭제 {} / 새로 넣은 조각 {} ({} ms)",
                    r.added(), r.updated(), r.unchanged(), r.moved(), r.deleted(), r.chunks(),
                    System.currentTimeMillis() - start);
        } finally {
            unloader.unloadEmbeddingModel();
        }
    }
}
