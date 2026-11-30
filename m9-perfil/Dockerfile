FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml ./pom.xml
COPY m9-perfil/pom.xml ./m9-perfil/pom.xml
COPY m9-perfil/src ./m9-perfil/src
RUN mvn -B -ntp -f m9-perfil/pom.xml package -DskipTests
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S -g 1001 appgroup && adduser -S -u 1001 -G appgroup appuser
COPY --from=build --chown=appuser:appgroup /build/m9-perfil/target/m9-perfil-0.0.1-SNAPSHOT.jar /app/app.jar
USER appuser
EXPOSE 8089
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75","-jar","/app/app.jar"]
