FROM eclipse-temurin:21-jre

WORKDIR /app

COPY certs/us-east-2-bundle.pem /app/certs/us-east-2-bundle.pem
COPY target/*.jar app.jar

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
