# Three stages: build the web app with Node, build the jar with Maven, then run on a slim JRE.
# A fresh clone needs only Docker, no Node, Java or Maven.

# ---- Stage 0: build the web app (decision 0036) ----
FROM node:24-alpine AS web
WORKDIR /web
# Dependencies first, from the lock file exactly, so editing the app does not re-download them.
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --ignore-scripts --no-fund --no-audit
COPY frontend/ ./
RUN npm run build

# ---- Stage 1: build the jar (tests run in CI and locally with `mvn verify`; the image build skips them) ----
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
# Dependencies first, so editing source code does not re-download them.
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
# The built web app goes where the pom expects it, and Maven packs it into the jar as static files.
COPY --from=web /web/dist ./frontend/dist
RUN mvn -B -q -DskipTests package

# ---- Stage 2: the runtime image ----
FROM eclipse-temurin:21-jre
# The JVM, the database connection and the logs all run in UTC.
ENV TZ=UTC
# Never run as root.
RUN useradd --system --uid 10001 --no-create-home fincore
WORKDIR /app
COPY --from=build /build/target/fincore.jar /app/fincore.jar
COPY docker/healthcheck.sh /app/healthcheck.sh
RUN chmod 555 /app/healthcheck.sh
USER fincore
EXPOSE 8080
# Reports healthy only when the service AND its database connection are up.
HEALTHCHECK --interval=10s --timeout=5s --start-period=40s --retries=5 CMD ["/app/healthcheck.sh"]
# Size the heap from the container's memory limit; exit cleanly on SIGTERM (graceful shutdown is on).
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-Duser.timezone=UTC", "-jar", "/app/fincore.jar"]
