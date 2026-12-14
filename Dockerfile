FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /build
RUN apt-get update && apt-get install -y --no-install-recommends fonts-dejavu-core
COPY pom.xml .
COPY src src
RUN mvn -B package

FROM eclipse-temurin:25-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends fonts-dejavu-core && rm -rf /var/lib/apt/lists/*
WORKDIR /opt/maarto
COPY --from=build /build/target/payroll-1.0.jar app.jar
USER 10001
EXPOSE 8080
ENTRYPOINT ["java","-jar","app.jar"]
