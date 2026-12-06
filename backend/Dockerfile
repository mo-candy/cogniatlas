FROM maven:3.9.9-eclipse-temurin-21 AS builder
WORKDIR /app
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -DskipTests package

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY --from=builder /app/target/cogniatlas-backend-*.jar app.jar
EXPOSE 8180
ENTRYPOINT ["java", "-XX:+UseZGC", "-jar", "/app/app.jar"]
