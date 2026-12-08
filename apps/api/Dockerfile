# syntax=docker/dockerfile:1
# OncoTimeline API — Java 21 + Spring Boot 4.1.3
# Build (contexto é apps/, porque a API depende do módulo document-core):
#   docker build -f api/Dockerfile -t oncotimeline-api .
# A imagem é publicada no ECR pelo CI (.github/workflows/deploy.yml).

FROM maven:3.9-eclipse-temurin-21 AS builder
WORKDIR /app
COPY pom.xml ./
COPY document-core/pom.xml document-core/
COPY api/pom.xml api/
COPY worker/pom.xml worker/
COPY document-core/src document-core/src
# Instala o POM pai e o módulo compartilhado no repo local do builder; sem
# isso, a resolução de dependências da API procuraria o document-core (e o
# POM pai dele) no Central.
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp install -DskipTests -N
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp install -DskipTests -pl document-core
# Baixa as dependências da API antes do código (cache de camadas).
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp dependency:go-offline -pl api
COPY api/src api/src
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp package -DskipTests -pl api

FROM eclipse-temurin:21-jre AS runner
WORKDIR /app
RUN addgroup --system --gid 1001 app \
 && adduser --system --uid 1001 --ingroup app app
COPY --from=builder /app/api/target/*.jar app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
