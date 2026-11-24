package com.moa.assistant;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * 테스트용 가짜 임베딩: 글자가 같으면 같은 1024차원 벡터. Ollama 없이 ingest 흐름(조각·저장·권한 상속)을 검사하려고.
 * 검색 품질은 이걸로 보지 않는다 (진짜 bge-m3로 4일차에 측정).
 */
@TestConfiguration(proxyBeanMethods = false)
public class FakeEmbeddingConfiguration {

    @Bean
    @Primary
    FakeEmbeddingModel fakeEmbeddingModel() {
        return new FakeEmbeddingModel();
    }

    public static class FakeEmbeddingModel implements EmbeddingModel {

        public final AtomicInteger calls = new AtomicInteger();  // 몇 번 불렸나 (해시가 같으면 안 불려야 함)

        @Override
        public EmbeddingResponse call(EmbeddingRequest request) {
            calls.incrementAndGet();
            List<Embedding> out = new ArrayList<>();
            List<String> texts = request.getInstructions();
            for (int i = 0; i < texts.size(); i++) {
                out.add(new Embedding(vector(texts.get(i)), i));
            }
            return new EmbeddingResponse(out);
        }

        @Override
        public float[] embed(Document document) {
            return vector(document.getText());
        }

        public static float[] vector(String text) {
            Random r = new Random(text.hashCode());
            float[] v = new float[1024];
            for (int i = 0; i < v.length; i++) {
                v[i] = r.nextFloat() - 0.5f;
            }
            return v;
        }
    }
}
