FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml ./pom.xml
COPY m13-administracion/pom.xml ./m13-administracion/pom.xml
COPY m13-administracion/src ./m13-administracion/src
RUN mvn -B -ntp -f m13-administracion/pom.xml package -DskipTests
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S -g 1001 appgroup && adduser -S -u 1001 -G appgroup appuser
COPY --from=build --chown=appuser:appgroup /build/m13-administracion/target/m13-administracion-0.0.1-SNAPSHOT.jar /app/app.jar
USER appuser
EXPOSE 8093
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75","-jar","/app/app.jar"]
