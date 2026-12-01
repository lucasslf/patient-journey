# OncoTimeline API — Java 21 + Spring Boot 4.1.3
# Build: docker build -t oncotimeline-api .
# A imagem é publicada no ECR pelo CI (.github/workflows/deploy.yml).

FROM maven:3.9-eclipse-temurin-21 AS builder
WORKDIR /app
COPY pom.xml ./
# Baixa as dependências antes do código (aproveita o cache de camadas).
RUN mvn -B -ntp dependency:go-offline
COPY src ./src
RUN mvn -B -ntp package -DskipTests

FROM eclipse-temurin:21-jre AS runner
WORKDIR /app
RUN addgroup --system --gid 1001 app \
 && adduser --system --uid 1001 --ingroup app app
COPY --from=builder /app/target/*.jar app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
