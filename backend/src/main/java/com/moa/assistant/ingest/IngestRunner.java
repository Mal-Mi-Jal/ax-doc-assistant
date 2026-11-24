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

    IngestRunner(IngestService ingestService, OllamaModelUnloader unloader,
                 @Value("${app.ingest.docs-dir}") String docsDir) {
        this.ingestService = ingestService;
        this.unloader = unloader;
        this.docsDir = Path.of(docsDir).toAbsolutePath().normalize();
    }

    @Override
    public void run(ApplicationArguments args) {
        long start = System.currentTimeMillis();
        try {
            // docsDir = <저장소>/data/docs → 저장소 맨 위는 두 단계 위
            IngestService.IngestReport r = ingestService.ingestAll(docsDir, docsDir.getParent().getParent());
            log.info("ingest 끝: 추가 {} / 갱신 {} / 그대로 {} / 삭제 {} / 새로 넣은 조각 {} ({} ms)",
                    r.added(), r.updated(), r.unchanged(), r.deleted(), r.chunks(), System.currentTimeMillis() - start);
        } finally {
            unloader.unloadEmbeddingModel();
        }
    }
}
