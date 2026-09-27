FROM node:22.19-alpine@sha256:d2166de198f26e17e5a442f537754dd616ab069c47cc57b889310a717e0abbf9 AS frontend-build
WORKDIR /workspace/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY openapi /workspace/openapi
COPY frontend ./
RUN npm run build

FROM maven:3.9.11-eclipse-temurin-21@sha256:6fdc855a6ed81d288ca7ca37ac6ff5e9308b612485c0801d70b25a858c83d237 AS backend-build
WORKDIR /workspace/backend
COPY backend/pom.xml ./
RUN mvn -q -DskipTests dependency:go-offline
COPY backend/src ./src
COPY --from=frontend-build /workspace/frontend/dist ./src/main/resources/static
RUN mvn -q -DskipTests package

FROM eclipse-temurin:21-jre-alpine@sha256:51ab5e3302e7141ce665ca3ea85e8b5cd648eafbc3c0c90dd79d6537684e4555
RUN addgroup -S vzljot && adduser -S -G vzljot -u 10001 vzljot
WORKDIR /app
COPY --from=backend-build /workspace/backend/target/operations-platform-*.jar app.jar
RUN mkdir -p /app/tmp /app/artifacts && chown -R vzljot:vzljot /app
USER 10001
EXPOSE 8080
ENV JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=/app/tmp"
ENTRYPOINT ["java", "-jar", "/app/app.jar"]

