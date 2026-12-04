# Yubi High-Precision Bond Pricing Engine
#
# `make run` is the single-command entry point required by the challenge:
# it builds and runs the engine end-to-end on sample evaluation data.
# Measured locally at well under the 3-minute mandate; `make verify-timing`
# proves the containerised path too.

MVN      := mvn -B -ntp
JAR      := target/bond-engine-1.0.0.jar
SAMPLES  := tests/resources/sample
VAL_DATE := 2026-06-15
OUT      := out
IMAGE    := yubi-bond-engine:1.0.0

.DEFAULT_GOAL := run
.PHONY: run test bench docker-build docker-run verify-timing golden clean help

## run: build and price the sample portfolio end-to-end (the one command)
run:
	$(MVN) -q package -DskipTests
	java -jar $(JAR) \
		--termsheets $(SAMPLES)/termsheets.csv \
		--marketdata $(SAMPLES)/marketdata.csv \
		--valuation-date $(VAL_DATE) \
		--out $(OUT)

## test: full automated suite (unit, invariant, edge case, determinism)
test:
	$(MVN) test

## bench: JMH throughput benchmarks (separate module, never in the build path)
bench:
	$(MVN) -q install -DskipTests
	cd benchmarks && $(MVN) -q package
	java -jar benchmarks/target/benchmarks.jar

## docker-build: hermetic container build
docker-build:
	docker build -t $(IMAGE) .

## docker-run: build the image and run the sample portfolio inside it
docker-run: docker-build
	docker run --rm $(IMAGE)

## verify-timing: time a COLD container build and run against the 3-minute mandate
verify-timing:
	@echo "--- cold docker build + run, no cache ---"
	@start=$$(date +%s); \
	docker build --no-cache -t $(IMAGE) . > /dev/null && \
	docker run --rm $(IMAGE) > /dev/null; \
	end=$$(date +%s); \
	elapsed=$$((end - start)); \
	echo "elapsed: $${elapsed}s (mandate: 180s)"; \
	if [ $$elapsed -gt 180 ]; then echo "OVER BUDGET"; exit 1; else echo "within budget"; fi

## golden: regenerate the determinism golden hash (commit the result deliberately)
golden: run
	@python -c "import hashlib,pathlib; \
h=hashlib.sha256(pathlib.Path('$(OUT)/valuations.json').read_bytes()).hexdigest(); \
pathlib.Path('tests/resources/golden/sample-run.sha256').write_text(h+chr(10)); \
print('golden sha256:', h)"

## clean: remove build output
clean:
	$(MVN) -q clean
	cd benchmarks && $(MVN) -q clean
	rm -rf $(OUT)

## help: list targets
help:
	@grep -E '^## ' $(MAKEFILE_LIST) | sed 's/^## //'
