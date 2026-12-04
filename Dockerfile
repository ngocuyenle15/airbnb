# syntax=docker/dockerfile:1
# One Dockerfile for every Spring Boot service:
#   docker build --build-arg SERVICE=booking-service -t airbnb/booking-service .
# Image tags are pinned to a version; pin to a digest (image@sha256:...) in CI for reproducible builds.

FROM maven:3.9.9-eclipse-temurin-21 AS build
ARG SERVICE
WORKDIR /workspace
# Dependencies first so they are cached until pom.xml changes.
COPY ${SERVICE}/pom.xml ./pom.xml
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -ntp -q dependency:go-offline || true
COPY ${SERVICE}/src ./src
# Tests run in CI (and in build-jar.sh); the image build only packages.
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -ntp -q package -DskipTests && \
    jar_file="" && \
    for f in target/"${SERVICE}"-*.jar; do \
      case "$f" in *.original|*-sources.jar|*-javadoc.jar|*-plain.jar) continue ;; esac; \
      jar_file="$f"; break; \
    done && \
    test -n "$jar_file" && cp "$jar_file" /workspace/app.jar

FROM eclipse-temurin:21.0.5_11-jre-alpine
RUN apk add --no-cache tzdata && addgroup -S app && adduser -S app -G app
USER app
WORKDIR /app
COPY --from=build /workspace/app.jar /app/app.jar
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
