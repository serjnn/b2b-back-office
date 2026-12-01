FROM eclipse-temurin:17-jdk-alpine AS builder
WORKDIR /workspace
RUN apk add --no-cache curl unzip
COPY . .
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw
RUN --mount=type=cache,target=/root/.m2 ./mvnw -pl integration-gateway-service -am package -DskipTests -B

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
RUN addgroup -S appgroup && adduser -S appuser -G appgroup
COPY --from=builder /workspace/integration-gateway-service/target/integration-gateway-service-*.jar app.jar
USER appuser
EXPOSE 8084
ENTRYPOINT ["java", "-jar", "app.jar"]
