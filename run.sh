#!/usr/bin/env sh
set -eu

VAL_DATE="${1:-2026-06-15}"
TERMSHEETS="${2:-tests/resources/sample/termsheets.csv}"
MARKETDATA="${3:-tests/resources/sample/marketdata.csv}"
OUT="${OUT:-out}"
JAR="target/bond-engine-1.0.0.jar"

echo "==> building (tests are run separately via ./test.sh)"
mvn -B -ntp -q package -DskipTests

echo "==> pricing"
java -jar "$JAR" \
    --termsheets "$TERMSHEETS" \
    --marketdata "$MARKETDATA" \
    --valuation-date "$VAL_DATE" \
    --out "$OUT"
