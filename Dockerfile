# ============================================================================
# MenteNova - imagen de la aplicación (construcción en dos etapas)
#   1. "construccion": compila con Maven y JDK 17 y extrae las capas del jar.
#   2. "ejecucion": solo el JRE 17 y la aplicación, con un usuario sin privilegios.
# Las pruebas no se ejecutan aquí: corren en "mvnw verify" (local y CI).
# ============================================================================

FROM maven:3.9-eclipse-temurin-17 AS construccion
WORKDIR /build

# Primero solo el pom: las dependencias quedan en caché mientras el pom no cambie.
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline

COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q package -DskipTests \
    && cp target/mentenova-*.jar app.jar \
    && java -Djarmode=tools -jar app.jar extract --layers --launcher --destination capas


FROM eclipse-temurin:17-jre

ENV TZ=America/Lima \
    LOG_PATH=/app/logs \
    JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"

# Parches de seguridad publicados para los paquetes de la imagen base (detectados con OSV-Scanner).
RUN apt-get update \
    && apt-get upgrade -y --no-install-recommends \
    && rm -rf /var/lib/apt/lists/*

RUN groupadd --system mentenova \
    && useradd --system --gid mentenova --home-dir /app --shell /usr/sbin/nologin mentenova \
    && mkdir -p /app/logs \
    && chown -R mentenova:mentenova /app

WORKDIR /app

# Capas de menos a más cambiantes: una edición de código solo reconstruye la última.
COPY --from=construccion --chown=mentenova:mentenova /build/capas/dependencies/ ./
COPY --from=construccion --chown=mentenova:mentenova /build/capas/spring-boot-loader/ ./
COPY --from=construccion --chown=mentenova:mentenova /build/capas/snapshot-dependencies/ ./
COPY --from=construccion --chown=mentenova:mentenova /build/capas/application/ ./

USER mentenova
EXPOSE 8080
VOLUME ["/app/logs"]

HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
    CMD curl -fsS http://localhost:8080/mentenova/actuator/health || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
