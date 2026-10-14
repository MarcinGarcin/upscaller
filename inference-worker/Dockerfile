FROM maven:3.9.6-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn dependency:go-offline -B
COPY src ./src
RUN mvn clean package -Dmaven.test.skip=true

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN groupadd --system appgroup && useradd --system --gid appgroup --no-create-home --home-dir /app appuser
COPY --from=build /app/target/*.jar app.jar
USER appuser
ENV JAVA_OPTS="-Djava.awt.headless=true -XX:MaxRAMPercentage=50 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8083
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]