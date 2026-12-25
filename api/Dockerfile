# ---- build ----
FROM gradle:9.9-jdk21 AS build
WORKDIR /src
COPY settings.gradle build.gradle ./
RUN gradle dependencies --no-daemon -q > /dev/null || true
COPY src ./src
RUN gradle bootJar --no-daemon -x test

# ---- run ----
FROM eclipse-temurin:21-jre
RUN useradd --system --uid 1001 icca
WORKDIR /app
COPY --from=build /src/build/libs/icca-api.jar app.jar
USER icca
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
