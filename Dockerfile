# syntax=docker/dockerfile:1

# --- Stage 1: Build Spring Boot executable JAR ---
FROM eclipse-temurin:25-jdk AS builder
WORKDIR /workspace

COPY mvnw pom.xml ./
COPY .mvn ./.mvn
RUN chmod +x ./mvnw && ./mvnw --batch-mode --no-transfer-progress dependency:go-offline

COPY src ./src
RUN ./mvnw --batch-mode --no-transfer-progress -DskipTests package

# --- Stage 2: Minimal non-root runtime image ---
FROM eclipse-temurin:25-jre AS runtime
WORKDIR /app

RUN groupadd --system edurepo \
    && useradd --system --gid edurepo --home-dir /app --shell /usr/sbin/nologin edurepo \
    && mkdir -p /app/uploads \
    && chown -R edurepo:edurepo /app

COPY --from=builder --chown=edurepo:edurepo /workspace/target/EduRepo-*.jar /app/app.jar

USER edurepo
EXPOSE 8080

ENV SPRING_PROFILES_ACTIVE=prod \
    UPLOAD_DIR=/app/uploads \
    JAVA_OPTS="-XX:MaxRAMPercentage=75.0 -XX:+UseG1GC -Dfile.encoding=UTF-8"

HEALTHCHECK --interval=30s --timeout=5s --start-period=45s --retries=3 \
    CMD curl -fsS http://127.0.0.1:8080/actuator/health/liveness || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
