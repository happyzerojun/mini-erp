FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B -DskipTests package

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 1001 erp
USER erp
WORKDIR /app
COPY --from=build /src/target/mini-erp-0.1.0.jar app.jar
EXPOSE 18480
ENTRYPOINT ["java", "-jar", "app.jar"]
