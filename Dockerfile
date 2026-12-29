# syntax=docker/dockerfile:1

ARG BUILD_IMAGE=container-registry.oracle.com/graalvm/native-image:25i6-25.0.5.1-ol10

FROM ${BUILD_IMAGE} AS build
WORKDIR /workspace
COPY build.gradle.kts settings.gradle.kts gradle.properties ./
COPY gradle gradle
RUN --mount=type=cache,target=/root/.gradle java -jar gradle/wrapper/gradle-wrapper.jar --no-daemon --console=plain dependencies > /dev/null
COPY src src

FROM build AS instrumented-build
RUN --mount=type=cache,target=/root/.gradle java -jar gradle/wrapper/gradle-wrapper.jar --no-daemon --console=plain nativeCompile -Ppgo=--pgo-instrument
RUN java src/pgo/java/TrainingRun.java build/native/nativeCompile/surf-authserver default.iprof

FROM build AS native-build
COPY --from=instrumented-build /workspace/default.iprof .
RUN --mount=type=cache,target=/root/.gradle java -jar gradle/wrapper/gradle-wrapper.jar --no-daemon --console=plain nativeCompile -Ppgo=--pgo=/workspace/default.iprof

FROM build AS jvm-build
RUN --mount=type=cache,target=/root/.gradle java -jar gradle/wrapper/gradle-wrapper.jar --no-daemon --console=plain bootJar \
    && java -Djarmode=tools -jar build/libs/surf-authserver.jar extract --destination extracted

FROM eclipse-temurin:25-jre AS jvm
WORKDIR /app
RUN useradd --system authserver
COPY --from=busybox:1-musl /bin/busybox /usr/local/bin/wget
COPY --from=jvm-build /workspace/extracted/lib lib
COPY --from=jvm-build /workspace/extracted/surf-authserver.jar .
ENV JAVA_TOOL_OPTIONS="-XX:+UseSerialGC -XX:+UseCompactObjectHeaders -Xmx96m -XX:MaxDirectMemorySize=32m --enable-native-access=ALL-UNNAMED -XX:+ExitOnOutOfMemoryError -Dspring.aot.enabled=true"
RUN java -XX:AOTCacheOutput=app.aot -Dspring.context.exit=onRefresh -jar surf-authserver.jar
USER authserver
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --start-period=20s \
    CMD wget -q -O /dev/null "http://${SERVER_ADDRESS:-127.0.0.1}:${SERVER_PORT:-8080}/actuator/health" || exit 1
ENTRYPOINT ["java", "-XX:AOTCache=app.aot", "-jar", "surf-authserver.jar"]

FROM gcr.io/distroless/base-debian13:debug-nonroot AS native
COPY --from=native-build /workspace/build/native/nativeCompile/surf-authserver /surf-authserver
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --start-period=5s \
    CMD ["/busybox/sh", "-c", "/busybox/wget -q -O /dev/null http://${SERVER_ADDRESS:-127.0.0.1}:${SERVER_PORT:-8080}/actuator/health"]
ENTRYPOINT ["/surf-authserver", "-XX:+ExitOnOutOfMemoryError"]
CMD ["-Xmx64m"]
