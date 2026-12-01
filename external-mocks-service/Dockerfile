FROM eclipse-temurin:17-jdk-alpine AS builder
WORKDIR /workspace
RUN apk add --no-cache maven
COPY . .
RUN mvn -pl external-mocks-service -am package -DskipTests -B

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
RUN addgroup -S appgroup && adduser -S appuser -G appgroup
COPY --from=builder /workspace/external-mocks-service/target/external-mocks-service-*.jar app.jar
USER appuser
EXPOSE 8085
ENTRYPOINT ["java", "-jar", "app.jar"]
