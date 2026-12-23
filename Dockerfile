# ---------- build stage ----------
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build

# Copy only the pom first so the dependency layer is cached
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
RUN mvn -B -q -DskipTests package

# ---------- runtime stage ----------
FROM eclipse-temurin:17-jre
LABEL org.opencontainers.image.title="PrjMngBOM" \
      org.opencontainers.image.description="Self-hosted project management with BOM cost accounting"

WORKDIR /app
COPY --from=build /build/target/pmb.jar /app/app.jar

ENV PMB_DATA_DIR=/data \
    PMB_PORT=8080 \
    PMB_HOST=0.0.0.0 \
    PMB_DEMO=false \
    TZ=Asia/Shanghai \
    LANG=C.UTF-8

RUN mkdir -p /data
VOLUME ["/data"]
EXPOSE 8080

# Small-memory friendly: let the heap follow the container memory limit
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-XX:+UseSerialGC", \
            "-Dfile.encoding=UTF-8", "-Duser.timezone=Asia/Shanghai", \
            "-jar", "/app/app.jar"]
