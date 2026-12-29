# syntax=docker/dockerfile:1

FROM maven:3.9-eclipse-temurin-21-alpine@sha256:308cba8b638ed7e4658cea3f8399066219466211c805f6d5728c3c9c7614661b AS builder
WORKDIR /workspace

COPY pom.xml ./
RUN mvn -B -ntp dependency:go-offline

COPY src src
COPY docs/import-contract/samples docs/import-contract/samples
COPY deploy/staging/compose.staging.yaml deploy/staging/compose.staging.yaml
COPY deploy/staging/.env.staging.example deploy/staging/.env.staging.example
RUN mvn -B -ntp package

FROM eclipse-temurin:21-jre-alpine@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70 AS runtime
WORKDIR /app

RUN apk upgrade --no-cache \
    && addgroup -S appgroup && adduser -S appuser -G appgroup \
    && mkdir -p /var/lib/qnu-events/evidence /var/lib/qnu-events/evidence-archive \
    && chown -R appuser:appgroup /app /var/lib/qnu-events

COPY --from=builder /workspace/target/*.jar /app/app.jar

USER appuser
ENV SERVER_PORT=8080 \
    APP_STORAGE_EVIDENCE_DIR=/var/lib/qnu-events/evidence \
    APP_RETENTION_ARCHIVE_DIR=/var/lib/qnu-events/evidence-archive \
    JAVA_OPTS="-XX:MaxRAMPercentage=75.0"

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
  CMD wget -qO- http://127.0.0.1:8080/actuator/health/readiness || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
