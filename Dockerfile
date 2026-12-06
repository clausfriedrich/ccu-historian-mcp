# syntax=docker/dockerfile:1

# Container image of ccu-historian-mcp in HTTP mode (Streamable HTTP with bearer token).
# Build:  docker build --platform linux/amd64 -t ccu-historian-mcp .
# All configuration comes from environment variables at runtime, see README.md.
# Nothing about the Historian (address, key) or the token is baked into the image.

# --- Build stage: Maven with JDK 25 ----------------------------------------------------------
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /src

COPY pom.xml .
COPY src ./src
# A test checks that the documented example file is valid.
COPY examples ./examples

# The cache mount keeps the local Maven repository between builds (needs BuildKit).
# "package" also runs the tests.
RUN --mount=type=cache,target=/root/.m2 \
    mvn --batch-mode --no-transfer-progress package \
 && cp target/ccu-historian-mcp-*-all.jar /ccu-historian-mcp.jar

# --- Runtime stage: JRE 25 only --------------------------------------------------------------
FROM eclipse-temurin:25-jre

LABEL org.opencontainers.image.title="ccu-historian-mcp" \
      org.opencontainers.image.description="Read-only MCP server for the HomeMatic CCU-Historian" \
      org.opencontainers.image.source="https://github.com/clausfriedrich/ccu-historian-mcp" \
      org.opencontainers.image.licenses="MIT"

# Unprivileged system user without a login shell; the server needs no write access.
RUN useradd --system --uid 10001 --no-create-home --shell /usr/sbin/nologin mcp

WORKDIR /app
COPY --from=build /ccu-historian-mcp.jar /app/ccu-historian-mcp.jar

ENV MCP_TRANSPORT=http \
    MCP_PORT=8765 \
    MCP_BIND_ADDRESS=0.0.0.0

USER mcp
EXPOSE 8765

# The image contains neither curl nor wget; the check runs as a small Java class from the JAR.
# SerialGC and C1 only keep this short-lived JVM small and fast.
HEALTHCHECK --interval=30s --timeout=10s --start-period=30s --retries=3 \
    CMD ["java", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-cp", "/app/ccu-historian-mcp.jar", \
         "de.clausfriedrich.ccuhistorianmcp.http.HealthCheck"]

# The base image's ENTRYPOINT (/__cacert_entrypoint.sh) stays in place and runs this command.
CMD ["java", "-jar", "/app/ccu-historian-mcp.jar"]
