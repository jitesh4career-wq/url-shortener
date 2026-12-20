# syntax=docker/dockerfile:1
# URL Shortener image. Spring Boot runs its own embedded Tomcat, so no separate Tomcat server is needed.

# ---- Stage 1: build the jar with the Maven Wrapper ----
FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN --mount=type=cache,target=/root/.m2 ./mvnw -q -B dependency:go-offline
COPY src src
COPY config config
# Tests, coverage and static checks run in `./mvnw verify` (CI and orchestrator gates), not in the image build.
RUN --mount=type=cache,target=/root/.m2 ./mvnw -q -B package -DskipTests \
    && cp target/url-shortener-*.jar app.jar

# ---- Stage 2: small runtime image (JRE only) ----
FROM eclipse-temurin:21-jre
RUN groupadd --system app && useradd --system --gid app app
WORKDIR /app
COPY --from=build /workspace/app.jar app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
