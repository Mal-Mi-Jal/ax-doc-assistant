# 백엔드 이미지 (12일차). 저장소 맨 위에서: docker compose up -d --build
# 1단계: JDK + Gradle로 jar 만들기 (테스트는 Testcontainers가 Docker를 써야 해서 여기선 빼고, 개발 PC에서 ./gradlew test)
FROM eclipse-temurin:21.0.7_6-jdk-noble AS build
WORKDIR /src
# 의존성 먼저 (소스만 바뀌면 이 층은 캐시를 다시 씀 — 빌드가 빨라짐)
COPY gradlew settings.gradle build.gradle ./
COPY gradle gradle
RUN chmod +x gradlew && ./gradlew --no-daemon dependencies > /dev/null
COPY src src
RUN ./gradlew --no-daemon bootJar -x test && cp build/libs/assistant-*-SNAPSHOT.jar /app.jar

# 2단계: JRE + jar 하나만 (Gradle·소스는 안 들어감)
FROM eclipse-temurin:21.0.7_6-jre-noble
RUN groupadd --system app && useradd --system --gid app app   # root로 돌리지 않음
WORKDIR /app
COPY --from=build /app.jar /app/app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
