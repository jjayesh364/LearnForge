# syntax=docker/dockerfile:1

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace

COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
RUN mvn -B -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app

RUN groupadd --system --gid 1001 learnforge \
    && useradd --system --uid 1001 --gid 1001 --no-create-home learnforge

COPY --from=build /workspace/target/assessment-platform-backend-*.jar /app/app.jar
RUN chown -R 1001:1001 /app

USER 1001:1001

ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70.0 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"

EXPOSE 8081

ENTRYPOINT ["sh", "-c", "exec java -Dserver.port=${PORT:-8081} -jar /app/app.jar"]
