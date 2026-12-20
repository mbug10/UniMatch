# Builds the C++ engine and the Java server, then keeps only what is needed to run them.
FROM eclipse-temurin:17-jdk-jammy AS build
RUN apt-get update && apt-get install -y --no-install-recommends g++
WORKDIR /build
COPY src ./src
RUN mkdir -p classes bin \
 && g++ -std=c++17 -O2 -Wall -Wextra src/engine.cpp -ldl -o bin/engine \
 && javac --release 17 -d classes src/UniMatch.java \
 && jar cfe UniMatch.jar UniMatch -C classes .

FROM eclipse-temurin:17-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends libsqlite3-0 && rm -rf /var/lib/apt/lists/* \
 && useradd --create-home unimatch && mkdir -p /app/data && chown unimatch /app/data
WORKDIR /app
COPY --from=build /build/UniMatch.jar ./
COPY --from=build /build/bin ./bin
COPY src/schema.sql ./src/schema.sql
COPY web ./web
USER unimatch
ENV UNIMATCH_PUBLIC=1 PORT=10000
EXPOSE 10000
# The full JIT compiler stays on: it makes password hashing many times faster, which matters when a whole class signs up.
CMD ["java", "-XX:+UseSerialGC", "-Xmx256m", "-jar", "UniMatch.jar"]
