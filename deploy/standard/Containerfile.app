FROM docker.io/library/eclipse-temurin:21-jre-noble
RUN groupadd --gid 10001 tiny && useradd --uid 10001 --gid 10001 --create-home --home-dir /home/tiny --shell /usr/sbin/nologin tiny
WORKDIR /app
COPY --chown=10001:10001 app.jar /app/app.jar
USER tiny:tiny
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=65", "-jar", "/app/app.jar"]
