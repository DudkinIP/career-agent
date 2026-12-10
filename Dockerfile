FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src/main src/main
RUN mvn -B -DskipTests compile org.apache.maven.plugins:maven-dependency-plugin:3.8.1:copy-dependencies -DincludeScope=runtime

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN mkdir /app/logs && chown -R 10001:10001 /app
COPY --from=build /build/target/classes /app/classes
COPY --from=build /build/target/dependency /app/lib
USER 10001:10001
ENTRYPOINT ["java", "-cp", "/app/classes:/app/lib/*", "org.example.careeragent.CareerAgentApplication"]
