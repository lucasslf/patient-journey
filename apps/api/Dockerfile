# syntax=docker/dockerfile:1
# Patient Journey API — Java 21 + Spring Boot 4.1.3
# Build (contexto é apps/, porque a API depende do módulo document-core):
#   docker build -f api/Dockerfile -t oncotimeline-api .
# A imagem é publicada no ECR pelo CI (.github/workflows/deploy.yml).

FROM maven:3.9-eclipse-temurin-21@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS builder
WORKDIR /app
COPY pom.xml ./
COPY document-core/pom.xml document-core/
COPY api/pom.xml api/
COPY worker/pom.xml worker/
COPY document-core/src document-core/src
# -am (also-make) builds the parent POM and document-core in the same
# reactor, so resolution never depends on artifacts installed into the
# cache-mounted /root/.m2 by an earlier layer: BuildKit layer cache can be
# restored without the cache mount, which previously left document-core
# missing locally and Maven looked for it in Central.
# Baixa as dependências da API antes do código (cache de camadas).
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp dependency:go-offline -pl api -am
COPY api/src api/src
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp package -DskipTests -pl api -am

FROM eclipse-temurin:21-jre@sha256:deee19a121792ea973a52def16ed7c845f981a594df0d6a2720023b0d1ea256b AS runner
WORKDIR /app
RUN addgroup --system --gid 1001 app \
 && adduser --system --uid 1001 --ingroup app app
COPY --from=builder /app/api/target/*.jar app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
