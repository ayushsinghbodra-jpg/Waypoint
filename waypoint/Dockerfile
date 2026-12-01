# syntax=docker/dockerfile:1

# ---------- build ----------
FROM eclipse-temurin:25-jdk AS build
WORKDIR /app

# Dependencies first, in their own layer: editing source does not re-download them.
COPY gradlew .
COPY gradle gradle
COPY build.gradle settings.gradle ./
RUN chmod +x gradlew
RUN --mount=type=cache,target=/root/.gradle ./gradlew dependencies --no-daemon -q > /dev/null

COPY src src
RUN --mount=type=cache,target=/root/.gradle ./gradlew bootJar --no-daemon -x test \
 && JAR="$(ls build/libs/*.jar | grep -v -- '-plain' | head -n1)" \
 && java -Djarmode=tools -jar "$JAR" extract --layers --launcher --destination /app/extracted

# ---------- run ----------
FROM eclipse-temurin:25-jre AS run
WORKDIR /app

# Unprivileged user with a fixed uid, no shell login, no home directory.
RUN groupadd --system --gid 10001 waypoint \
 && useradd --system --uid 10001 --gid waypoint --no-create-home --shell /usr/sbin/nologin waypoint

# Layers from least to most frequently changed, so rebuilds reuse most of the image.
COPY --from=build /app/extracted/dependencies/ ./
COPY --from=build /app/extracted/spring-boot-loader/ ./
COPY --from=build /app/extracted/snapshot-dependencies/ ./
COPY --from=build /app/extracted/application/ ./

USER 10001:10001
EXPOSE 8080

ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"

# The JRE image has no curl or wget; bash's /dev/tcp is enough to ask the readiness probe.
HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=6 \
  CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/8080 && printf 'GET /actuator/health/readiness HTTP/1.0\\r\\nHost: localhost\\r\\n\\r\\n' >&3 && head -n1 <&3 | grep -q ' 200 '"]

ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
