# ---- Build ----
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
# Las pruebas (incluida la de Testcontainers) corren en el pipeline con `mvn verify`, no en la imagen.
RUN mvn -B -q -Dmaven.test.skip=true package \
    && cp target/order-api-*.jar app.jar \
    && java -Djarmode=tools -jar app.jar extract --destination extracted

# ---- Runtime ----
FROM eclipse-temurin:25-jre-alpine
RUN addgroup -g 10001 app && adduser -D -u 10001 -G app app
WORKDIR /app
COPY --from=build /build/extracted/ ./
# Sin AOT cache (-XX:AOTCacheOutput): el entrenamiento necesita arrancar la app y Flyway/JPA
# exigen PostgreSQL ya en la fase de refresh del contexto, así que no funciona sin BD (ver README).
USER 10001
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-jar", "app.jar"]
