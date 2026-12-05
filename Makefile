MVN      := mvn -B -ntp
JAR      := target/bond-engine-1.0.0.jar
SAMPLES  := tests/resources/sample
BENCHDIR := tests/resources/benchmark
VAL_DATE := 2026-06-15
OUT      := out
IMAGE    := yubi-bond-engine:1.0.0

.DEFAULT_GOAL := run
.PHONY: run test bench benchmark-data psu-data docker-build docker-run verify-timing golden clean help

run:
	$(MVN) -q package -DskipTests
	java -jar $(JAR) \
		--termsheets $(SAMPLES)/termsheets.csv \
		--marketdata $(SAMPLES)/marketdata.csv \
		--elasticity $(SAMPLES)/elasticity.csv \
		--valuation-date $(VAL_DATE) \
		--benchmark \
		--out $(OUT)

test:
	$(MVN) test

benchmark-data:
	$(MVN) -q package -DskipTests
	java -jar $(JAR) \
		--termsheets $(BENCHDIR)/termsheets.csv \
		--marketdata $(BENCHDIR)/marketdata.csv \
		--coupon-schedule $(BENCHDIR)/coupon-schedule.csv \
		--amortization $(BENCHDIR)/amortization.csv \
		--elasticity $(BENCHDIR)/elasticity.csv \
		--valuation-date 2026-12-07 \
		--out $(OUT)/benchmark

psu-data:
	$(MVN) -q package -DskipTests
	java -jar $(JAR) \
		--termsheets $(BENCHDIR)/psu-termsheets.csv \
		--marketdata $(BENCHDIR)/psu-marketdata.csv \
		--valuation-date 2026-12-04 \
		--out $(OUT)/psu

bench:
	$(MVN) -q install -DskipTests
	cd benchmarks && $(MVN) -q package
	java -jar benchmarks/target/benchmarks.jar

docker-build:
	docker build -t $(IMAGE) .

docker-run: docker-build
	docker run --rm $(IMAGE)

verify-timing:
	@start=$$(date +%s); \
	docker build --no-cache -t $(IMAGE) . > /dev/null && \
	docker run --rm $(IMAGE) > /dev/null; \
	end=$$(date +%s); \
	elapsed=$$((end - start)); \
	echo "cold build + run: $${elapsed}s (mandate: 180s)"; \
	if [ $$elapsed -gt 180 ]; \
	then echo "OVER BUDGET"; exit 1; \
	else echo "within budget"; fi

golden: run
	@python -c "import hashlib,pathlib; h=hashlib.sha256(pathlib.Path('$(OUT)/valuations.json').read_bytes()).hexdigest(); pathlib.Path('tests/resources/golden/sample-run.sha256').write_text(h+chr(10)); print('golden sha256:', h)"

clean:
	$(MVN) -q clean
	cd benchmarks && $(MVN) -q clean

help:
	@echo "run             build and price the sample portfolio end-to-end"
	@echo "test            full automated suite"
	@echo "benchmark-data  price the four supplied instruments, schedules included"
	@echo "psu-data        price the two supplied PSU bonds (2026-12-04)"
	@echo "bench           JMH throughput benchmarks"
	@echo "docker-build    build the container image"
	@echo "docker-run      build the image and run it"
	@echo "verify-timing   time a cold container build against the 3-minute mandate"
	@echo "golden          regenerate the determinism golden hash"
	@echo "clean           remove Maven build output"
