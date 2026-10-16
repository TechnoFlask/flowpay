# One Dockerfile for every service; each build produces that service's own image.
# Expects the boot jar to be built first: ./gradlew bootJar
#   docker build --build-arg SERVICE=kyc-service -t flowpay/kyc-service:dev .

FROM eclipse-temurin:25-jre AS builder
ARG SERVICE
WORKDIR /builder
COPY services/${SERVICE}/build/libs/*.jar application.jar
RUN java -Djarmode=tools -jar application.jar extract --layers --destination extracted

FROM eclipse-temurin:25-jre
RUN useradd --system --no-create-home --uid 10001 flowpay
WORKDIR /application

# Least to most frequently changing
COPY --from=builder /builder/extracted/dependencies/ ./
COPY --from=builder /builder/extracted/spring-boot-loader/ ./
COPY --from=builder /builder/extracted/snapshot-dependencies/ ./
COPY --from=builder /builder/extracted/application/ ./

ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
# Compose hostnames and JSON logs (flowpay-platform.yml)
ENV SPRING_PROFILES_ACTIVE=docker

USER flowpay

ENTRYPOINT ["java", "-jar", "application.jar"]
