FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml ./pom.xml
COPY m11-reportes/pom.xml ./m11-reportes/pom.xml
COPY m11-reportes/src ./m11-reportes/src
RUN mvn -B -ntp -f m11-reportes/pom.xml package -DskipTests
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S -g 1001 appgroup && adduser -S -u 1001 -G appgroup appuser
COPY --from=build --chown=appuser:appgroup /build/m11-reportes/target/m11-reportes-0.0.1-SNAPSHOT.jar /app/app.jar
USER appuser
EXPOSE 8091
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75","-jar","/app/app.jar"]
