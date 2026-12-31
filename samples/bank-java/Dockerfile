# Stage 1: Build stage
FROM eclipse-temurin:21 AS builder
WORKDIR /workspace

# Copy source and build configurations
COPY gradlew .
COPY gradle gradle
COPY build.gradle.kts settings.gradle.kts .editorconfig ./
COPY finsim-core finsim-core
COPY finsim-registry finsim-registry
COPY finsim-sim finsim-sim
COPY finsim-api finsim-api
COPY finsim-cli finsim-cli
COPY samples/bank-java samples/bank-java
COPY samples/atm-java samples/atm-java

# Ensure executable permissions and Unix line endings for gradlew
RUN sed -i 's/\r$//' gradlew && chmod +x gradlew

# Always built from the sources above: .dockerignore keeps the host's own build output out
RUN ./gradlew :sample-bank-java:bootJar --no-daemon -x test && \
    mkdir -p /build-output && \
    cp $(ls samples/bank-java/build/libs/*.jar | grep -v 'plain') /build-output/app.jar

# Stage 2: Minimal runtime image
FROM eclipse-temurin:21
WORKDIR /app

RUN groupadd -g 1001 finsim && useradd -u 1001 -g finsim -s /bin/false finsim
USER finsim

COPY --from=builder /build-output/app.jar app.jar

EXPOSE 9001 9002
ENTRYPOINT ["java", "-jar", "app.jar"]
