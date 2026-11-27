package com.moa.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;

import com.moa.assistant.answer.AnswerService;
import com.moa.assistant.ingest.IngestService;

/**
 * ./gradlew ingest · evalSearch · evalAnswer는 웹 서버 없이(web-application-type=none) 켠다.
 * 6일차 보안 설정이 웹 전용 부품을 요구해서 이 작업들이 9일차까지 아무도 모르게 안 켜졌음 → 다시 안 생기게 고정.
 */
@Import({TestcontainersConfiguration.class, FakeEmbeddingConfiguration.class})
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class NonWebStartupTests {

    @Autowired
    ApplicationContext context;

    @Test
    void ingestAndEvaluationJobsCanStartWithoutAWebServer() {
        assertThat(context.getBean(IngestService.class)).isNotNull();
        assertThat(context.getBean(AnswerService.class)).isNotNull();
        assertThat(context.containsBean("filterChain")).as("보안 필터는 웹 서버일 때만").isFalse();
    }
}
