# Build
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B package -DskipTests

# Run (fonts are bundled in the jar, so no font packages are needed)
FROM eclipse-temurin:21-jre
ENV TZ=Europe/Istanbul
WORKDIR /app
COPY --from=build /app/target/morning-print-*.jar app.jar
EXPOSE 8080
# Keep memory low for small free-tier instances
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-Djava.awt.headless=true", "-jar", "app.jar"]
