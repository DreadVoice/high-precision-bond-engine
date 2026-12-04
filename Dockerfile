FROM maven:3.9.9-eclipse-temurin-21@sha256:3a4ab3276a087bf276f79cae96b1af04f53731bec53fb2e651aca79e4b10211e AS build

WORKDIR /build

COPY .mvn/ ./.mvn/
COPY pom.xml ./
RUN mvn -B -ntp dependency:go-offline

COPY src/ ./src/
COPY tests/ ./tests/

RUN mvn -B -ntp -o package -DskipTests

FROM eclipse-temurin:21-jre@sha256:6685f53f44eb3e4878625c6995e05384066e9d400df2eb18fcc7888740492ec7 AS runtime

WORKDIR /app
COPY --from=build /build/target/bond-engine-1.0.0.jar ./bond-engine.jar
COPY tests/resources/sample/ ./data/

ENTRYPOINT ["java", "-jar", "/app/bond-engine.jar"]
CMD ["--termsheets", "/app/data/termsheets.csv", \
     "--marketdata", "/app/data/marketdata.csv", \
     "--elasticity", "/app/data/elasticity.csv", \
     "--valuation-date", "2026-06-15", \
     "--out", "/app/out"]
