FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /src
COPY backend/lib/mysql-connector-j-8.4.0.jar /src/backend/lib/mysql-connector-j-8.4.0.jar
COPY backend/*.java /src/backend/
RUN mkdir -p /app/classes && \
    javac --release 21 -encoding UTF-8 -cp "/src/backend/lib/mysql-connector-j-8.4.0.jar" -d /app/classes /src/backend/*.java

FROM eclipse-temurin:21-jre-jammy
WORKDIR /app
RUN groupadd --system mnp && useradd --system --gid mnp --home-dir /app --no-create-home mnp
COPY --from=build /app/classes /app/classes
COPY backend/lib/mysql-connector-j-8.4.0.jar /app/lib/mysql-connector-j-8.4.0.jar
COPY *.html /app/web/
COPY css /app/web/css
COPY js /app/web/js
COPY admin /app/web/admin
RUN chown -R mnp:mnp /app
USER mnp
ENV PORT=8080
ENV WEB_ROOT=/app/web
EXPOSE 8080
CMD ["sh", "-c", "exec java -cp \"/app/classes:/app/lib/mysql-connector-j-8.4.0.jar\" MnpApplication"]
