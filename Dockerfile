# Stage 1: Build the application
FROM maven:3.9-eclipse-temurin-25 AS build

WORKDIR /build

RUN apt-get update && apt-get install -y --no-install-recommends fonts-dejavu-core && rm -rf /var/lib/apt/lists/*

ENV PDF_FONT=/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf

COPY pom.xml .
COPY src src

RUN mvn -B package

# Stage 2: Run the application
FROM eclipse-temurin:25-jre

RUN apt-get update && apt-get install -y --no-install-recommends fonts-dejavu-core && rm -rf /var/lib/apt/lists/*

ENV PDF_FONT=/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf

WORKDIR /opt/maarto

COPY --from=build /build/target/payroll-1.0.jar app.jar
COPY docker-entrypoint.sh .

USER 10001

EXPOSE 10000

ENTRYPOINT ["/bin/sh","/opt/maarto/docker-entrypoint.sh"]