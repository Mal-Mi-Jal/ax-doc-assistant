package com.moa.assistant.config;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 한 번 실행하고 끝나는 작업(ingest, 평가) 뒤에 Ollama 모델을 GPU에서 바로 내린다 (keep_alive: 0).
 * <p>
 * 이유: spring.ai.ollama.embedding.options.keep-alive를 1m으로 줘도 실제 요청에는 기본 5분이 남는 것을 확인함 (2026-11-24).
 * Ollama에 직접 keep_alive:"1m"/0을 보내면 지켜지므로, 작업 끝에 직접 내리는 쪽이 확실하다.
 * 이 PC는 2026-10-30 GPU 드라이버 멈춤 이력이 있어 GPU를 오래 잡아 두지 않는다 (CLAUDE.md 3장).
 */
@Component
public class OllamaModelUnloader {

    private static final Logger log = LoggerFactory.getLogger(OllamaModelUnloader.class);

    private final String baseUrl;
    private final String embeddingModel;
    private final String chatModel;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    public OllamaModelUnloader(@Value("${spring.ai.ollama.base-url}") String baseUrl,
                               @Value("${spring.ai.ollama.embedding.options.model}") String embeddingModel,
                               @Value("${spring.ai.ollama.chat.model:}") String chatModel) {
        this.baseUrl = baseUrl;
        this.embeddingModel = embeddingModel;
        this.chatModel = chatModel;
    }

    public void unloadEmbeddingModel() {
        post("/api/embed", "{\"model\":\"" + embeddingModel + "\",\"input\":\"unload\",\"keep_alive\":0}", embeddingModel);
    }

    /**
     * 답변 모델을 내림. 주의: Ollama는 안 올라가 있는 모델에 이 요청을 받으면 먼저 올림 →
     * 답변 모델을 실제로 쓴 작업(평가·서버 종료)에서만 부른다.
     */
    public void unloadChatModel() {
        if (!chatModel.isBlank()) {
            post("/api/generate", "{\"model\":\"" + chatModel + "\",\"keep_alive\":0}", chatModel);
        }
    }

    private void post(String path, String body, String model) {
        try {
            HttpResponse<Void> res = http.send(HttpRequest.newBuilder(URI.create(baseUrl + path))
                    .timeout(Duration.ofSeconds(60)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.discarding());
            log.info("Ollama {} 모델을 GPU에서 내림 (HTTP {})", model, res.statusCode());
        } catch (Exception e) {
            log.warn("Ollama 모델 내리기 실패 ({}). 직접: ollama stop {}", e.getMessage(), model);
        }
    }
}
