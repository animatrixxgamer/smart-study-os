# Smart Study OS API — Ktor server image.
#
# Multi-stage: Gradle does the build inside the container so the deploy host needs nothing but
# Docker. The runner image is JRE-only, which keeps the final image small and the attack
# surface minimal. The server is a separate Gradle build (server/settings.gradle.kts) that
# shares the pure-JVM core modules, so the build context is the repo root.
#
# Build (from repo root):
#   docker build -t smartstudy-api -f server/Dockerfile .
# Run locally:
#   docker run -p 8080:8080 -e AUTH_SECRET=... smartstudy-api

# ---- build stage --------------------------------------------------------------------------
FROM gradle:8.10.2-jdk17 AS build
WORKDIR /home/gradle/project

# Copy only what the server build needs (the repo root catalog + the shared core modules +
# the server itself). Copying the settings files first gives Docker a cacheable dependency
# layer: the expensive dependency download only re-runs when those files change.
COPY gradle/ gradle/
COPY gradlew settings.gradle.kts ./
COPY gradle/libs.versions.toml gradle/libs.versions.toml
COPY core/ core/
COPY server/ server/

# The server build resolves the same version catalog from the repo root.
RUN chmod +x gradlew && ./gradlew -p server --no-daemon test installDist

# ---- runtime stage ------------------------------------------------------------------------
FROM eclipse-temurin:17-jre
WORKDIR /app

# Run as a non-root user; the container only needs to read its own jar and bind 8080.
RUN useradd --system --uid 10001 retain
USER retain

COPY --from=build /home/gradle/project/server/build/install/smartstudy-server/ ./

# Fly.io routes TLS→HTTP on this port; PORT is overridden by the platform at runtime.
ENV PORT=8080
EXPOSE 8080

CMD ["bin/smartstudy-server"]
