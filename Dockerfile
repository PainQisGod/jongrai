# Builds and runs Jongrai on Render (or any Docker host).
# Render sets PORT, so the server listens on it on every address.
FROM eclipse-temurin:17-jdk AS build
WORKDIR /app
COPY src ./src
COPY build.sh ./
RUN chmod +x build.sh && ./build.sh

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/out ./out
COPY data ./data
COPY web ./web
# Render's free machine has 512 MB, so keep the heap well under it.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC -Xss512k"
EXPOSE 8080
CMD ["java", "-cp", "out", "jongrai.WebServer"]
