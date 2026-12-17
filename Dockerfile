# syntax=docker/dockerfile:1

# 1) Frontend Angular
FROM node:22-bookworm-slim AS frontend
WORKDIR /frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
RUN npm run build

# 2) Backend Spring Boot (la SPA se embebe en static/)
FROM maven:3.9.9-eclipse-temurin-17 AS backend
WORKDIR /build
COPY pom.xml ./
RUN mvn -B -q dependency:go-offline
COPY src ./src
COPY --from=frontend /frontend/dist/asistente-ui/browser/ ./src/main/resources/static/
RUN mvn -B -q -DskipTests package \
    && cp target/asistente-bi-*.jar /build/app.jar

# 3) Imagen de ejecución, solo JRE
FROM eclipse-temurin:17-jre
WORKDIR /app
RUN useradd --system --create-home --uid 10001 appuser \
    && mkdir -p /app/Fuentes \
    && chown -R appuser:appuser /app

COPY --from=backend --chown=appuser:appuser /build/app.jar /app/app.jar

USER appuser
EXPOSE 8080 8081
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75.0"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
