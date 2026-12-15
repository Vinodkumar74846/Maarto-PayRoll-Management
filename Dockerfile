FROM node:22-alpine AS ui
WORKDIR /ui
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/index.html frontend/tsconfig.json frontend/vite.config.ts ./
COPY frontend/public public
COPY frontend/src src
RUN npm run build

FROM maven:3.9-eclipse-temurin-25 AS build

WORKDIR /build

RUN apt-get update && apt-get install -y --no-install-recommends fonts-dejavu-core && rm -rf /var/lib/apt/lists/*

ENV PDF_FONT=/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf

COPY pom.xml .
COPY src src
COPY --from=ui /ui/dist/ src/main/resources/static/

RUN mvn -B package

FROM eclipse-temurin:25-jre

RUN apt-get update && apt-get install -y --no-install-recommends fonts-dejavu-core && rm -rf /var/lib/apt/lists/*

ENV PDF_FONT=/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf

WORKDIR /opt/maarto

COPY --from=build /build/target/payroll-1.0.jar app.jar

USER 10001

EXPOSE 10000

ENTRYPOINT ["java","-jar","/opt/maarto/app.jar"]
