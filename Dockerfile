FROM bellsoft/liberica-openjdk-alpine-musl:21@sha256:2ca723ca0fca65e94663e5cfed019356b34a0c50d51f97e728352f0be5c14835 AS build

WORKDIR /build

RUN wget -qO /tmp/m.tgz https://archive.apache.org/dist/maven/maven-3/3.9.9/binaries/apache-maven-3.9.9-bin.tar.gz  && echo "a555254d6b53d267965a3404ecb14e53c3827c09c3b94b5678835887ab404556bfaf78dcfe03ba76fa2508649dca8531c74bca4d5846513522404d48e8c4ac8b  /tmp/m.tgz" | sha512sum -c -  && tar -xzf /tmp/m.tgz -C /opt  && rm /tmp/m.tgz
ENV PATH="/opt/apache-maven-3.9.9/bin:$PATH"

COPY .mvn/ ./.mvn/
COPY pom.xml ./
COPY src/ ./src/

RUN mvn -B -ntp package -Dmaven.test.skip=true

FROM bellsoft/liberica-openjdk-alpine-musl:21@sha256:2ca723ca0fca65e94663e5cfed019356b34a0c50d51f97e728352f0be5c14835 AS runtime

WORKDIR /app
COPY --from=build /build/target/bond-engine-1.0.0.jar ./bond-engine.jar
COPY tests/resources/sample/ ./data/

ENTRYPOINT ["java", "-jar", "/app/bond-engine.jar"]
CMD ["--termsheets", "/app/data/termsheets.csv",      "--marketdata", "/app/data/marketdata.csv",      "--elasticity", "/app/data/elasticity.csv",      "--valuation-date", "2026-06-15",      "--out", "/app/out"]
