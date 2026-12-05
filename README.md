# Yubi Engineering Campus Challenge: Problem 1

## High-Precision Bond Pricing Engine

A deterministic, high-throughput fixed-income pricing engine. Given instrument
term sheets and market data, it produces clean and dirty prices, accrued
interest, yield to maturity, full risk sensitivities, weighted-average life and
cash-flow schedules, and proves its own correctness through an invariant test
suite rather than asserting it.

Fixed-rate bullet bonds, zero-coupon instruments, **step-up coupons** and
**amortizing principal** are one shape of data rather than four code paths, so
a declining notional is tracked through the schedule instead of assumed away.

**Java 21 · Maven · zero runtime dependencies.**

Requires a JDK 21 or newer and Maven 3.9 on `PATH`, or Docker alone for the
container route. Verified on JDK 21.0.13.1 and JDK 26, on Windows and Linux.

---

## One-command execution

```sh
./run.sh            # builds and prices the sample portfolio end-to-end
```

Equivalent entry points, all doing the same thing:

```sh
make run            # GNU Make
./run.ps1           # PowerShell
make docker-run     # hermetic container build and run
```

Measured end to end against the 3-minute mandate: **6.6 to 8.0s** from
`mvn clean` with a populated Maven cache, **46 to 69s** with an empty one, which
is what a fresh clone pays, and **77 to 121s** for a cold container build plus
run. The spread is network-bound; `dependency:go-offline` alone accounts for
about 90% of a cold container build. `make verify-timing` times a cold
`docker build --no-cache` plus run and fails if it exceeds 180 seconds. Figures
and method are in `BENCHMARK.md`.

The full test suite is a separate command, deliberately:

```sh
./test.sh           # or: make test   (235 tests)
```

Part of that suite runs over a generated out-of-sample portfolio of 1248
instruments, committed as CSV under `tests/resources/stress/`, which
deliberately covers what hand-written fixtures tend not to: day of month 29 to
31, February 29 at both ends, every day count and business day convention,
front and back stubs, step-up coupons, amortizing principal, tenors to fifty
years and yields through zero. It is plain input data, so the jar can be
pointed at it directly:

```sh
java -jar target/bond-engine-1.0.0.jar \
  --termsheets tests/resources/stress/termsheets.csv \
  --marketdata tests/resources/stress/marketdata.csv \
  --coupon-schedule tests/resources/stress/coupon-schedule.csv \
  --amortization tests/resources/stress/amortization.csv \
  --valuation-date 2026-06-30 --out out/stress
```

### Why tests are not in the container build

The mandate covers building and running *the solution* on sample data inside
three minutes. Running the suite inside `docker build` would put JUnit
resolution on the critical path for no evaluation benefit. The suite runs via
`./test.sh`, in CI on every push, and is the thing to run first when reviewing.

---

## Repository layout

```
yubi-challenge/
├── README.md                  architectural flow and run commands
├── SUBMISSION.md              technical write-up
├── Dockerfile                 multi-stage, base images pinned by digest
├── Makefile                   run / test / bench / verify-timing / golden
├── run.sh, run.ps1, test.sh   Make-free entry points
├── pom.xml                    exact versions, enforcer bans dynamic ones
├── .mvn/maven.config          resolver retry/backoff for registry rate limits
├── src/main/java/com/yubi/bondengine/
│   ├── conventions/           day counts, frequency, roll, calendars
│   ├── domain/                TermSheet, CashFlow, PricingResult, coupon
│   │                          and amortization schedules (sealed records)
│   ├── schedule/              coupon period generation, stubs, EOM
│   ├── pricing/               discounting, accrual, solvers, risk measures
│   ├── curves/                zero curve, log-linear DF interpolation
│   ├── elasticity/            price elasticity of demand
│   ├── batch/                 struct-of-arrays portfolio repricing
│   ├── io/                    CSV loaders, JSON and HTML writers
│   └── Main.java              CLI
├── tests/
│   ├── java/                  mirrors src packages
│   └── resources/
│       ├── sample/            sample term sheets and market data
│       ├── benchmark/         supplied instruments, schedules and curves
│       └── golden/            determinism hash
└── benchmarks/                standalone JMH project (off the build path)
```

Maven's test roots are pointed at `tests/` rather than `src/test/java` to match
the challenge's mandated schema.

---

## Architectural flow

```
termsheets.csv ──────┐
coupon-schedule.csv ─┤
amortization.csv ────┼──> loaders ──> TermSheet (validated record)
marketdata.csv ──────┘                           │
                                                  v
                                        ScheduleGenerator
                                   (backward from maturity, stubs, EOM)
                                                  │
                                                  v
                                         CashFlowBuilder
                              (remaining flows + accrued, in PERIOD space)
                                                  │
                        ┌─────────────────────────┼─────────────────────────┐
                        v                         v                         v
                  Discounting              YieldSolver                RiskMeasures
               (price from yield)      (yield from price:          (duration, DV01,
                                        Newton, Brent fallback)       convexity)
                        │                         │                         │
                        └─────────────────────────┼─────────────────────────┘
                                                  v
                                          PricingResult
                                                  │
                        ┌─────────────────────────┼─────────────────────────┐
                        v                         v                         v
                 JsonResultWriter          HtmlReportWriter            BondBatch
                 (valuations.json)           (report.html)        (struct-of-arrays,
                                                                   throughput path)
```

Layers import strictly downward. `conventions` and `domain` know nothing about
pricing; `pricing` knows nothing about I/O.

---

## Guaranteed invariants

Each of these is a law of the domain, asserted in the test suite, and most are
re-checked at runtime so an out-of-sample file fails loudly rather than
producing a quietly wrong report.

| Invariant | Where it is proved |
|---|---|
| Coupon equal to yield prices to **exactly 100** on a coupon date, under every convention | `BondPricerInvariantTest.parPricingIsExact` |
| `dirty == clean + accrued`, to 1e-12 | `PricingResult.assertPriceIdentity`, tested across a full period |
| Price is **strictly** decreasing in yield, no exceptions | `priceStrictlyDecreasingInYield` (600 points) |
| `yield(price(y)) == y` to 1e-10 | `roundTripParity` (400 randomised instruments, fixed seed) |
| Convexity strictly positive; modified < Macaulay duration | `convexityPositive` |
| Analytic duration matches a central finite difference | `RiskMeasuresTest` |
| DV01 and convexity jointly reproduce an actual 1bp reprice to second order | `dv01AndConvexityReproduceOneBasisPointMove` |
| Vectorised batch path matches the per-bond reference to 1e-12 | `BatchPricerTest` (250 randomised bonds) |
| Discount factors strictly decreasing, so forward rates stay positive | `ZeroCurveTest`, `CurveCsvLoaderTest` |
| Par generalises to amortizing debt: paying the discount rate on the outstanding balance prices to exactly 100 | `StepUpAmortizingTest.parHoldsForAmortizingBond` |
| A single-step fixed schedule reproduces the scalar-rate path **bit for bit** | `fixedScheduleReproducesScalarPath` |
| Principal cash flows sum to face value exactly, and only on tranche dates | `principalRepaymentsSumToFace` |
| A coupon is recomputable from the rate and notional printed on its own output row | `stepUpRateChangesOnContractDate` |
| Six supplied real instruments match a from-scratch independent valuation | `PsuBenchmarkTest`, `BENCHMARK.md` |
| A full pipeline run is byte-identical to a committed golden hash | `DeterminismTest` |
| Output is locale-independent | `outputIsLocaleIndependent` |
| **No valuation code reads the system clock** | `noSourceFileReadsTheClock` (static scan of `src/`) |

---

## Design decisions worth knowing

**Discounting happens in period space, not calendar-year space.** Each cash
flow carries its distance from settlement measured in coupon periods. If time
were measured in years, a semi-annual bond settling on a coupon date would
discount its next coupon by (actual days)/365, which is not exactly 0.5, and the
par-price invariant would fail in the eighth decimal. In period space the
exponents are exactly 1, 2, 3, … and par holds to the last bit.

**Validation lives in constructors.** `TermSheet` is a record that validates in
its compact constructor, so "a TermSheet exists" means "a TermSheet is
consistent". A class of edge cases becomes a type-level guarantee instead of a
runtime check that might not fire.

**Determinism is a design constraint, not a side effect.** The valuation date is
always an explicit argument; no float reduction is parallelised, because
floating-point addition is not associative; every map on an output path is
insertion-ordered; every number is formatted with `Locale.ROOT`.

**`double` throughout, `BigDecimal` only at the boundary.** Tolerance is declared
(1e-10 on round-trip parity) and asserted. `BigDecimal` in the core would cost
the vectorised path and buy nothing demonstrable.

**Stubs are flagged structurally, not inferred.** Odd periods pay a prorated
coupon. Detecting them by comparing period lengths is unreliable under
conventions whose regular periods are not exactly `1/frequency` long, so
`ScheduleGenerator` marks them explicitly.

**GraalVM native-image was evaluated and rejected.** Peak throughput on the hot
valuation loop depends on C2's profile-guided inlining and loop unrolling,
which AOT forfeits; and native-image build time alone violates the 3-minute
constraint. Startup latency, the thing AOT optimises, is irrelevant to a batch
workload.

---

## Supported conventions

**Day counts:** ACT/360, ACT/365F, 30/360 (Bond Basis, ISDA 4.16(f)), 30/360 US
(SIA, with both end-of-February rules), 30E/360 (Eurobond), ACT/ACT ISMA.

**Frequencies:** zero-coupon, annual, semi-annual, quarterly, monthly.

**Roll conventions:** none, following, modified following, preceding, with an
injectable holiday calendar. No holiday table is hardcoded, because a baked-in
calendar would be exactly the kind of over-fitted lookup the challenge
disqualifies.

**Irregular structures:** front stubs (explicit or implicit), back stubs,
end-of-month rolls including February in leap and non-leap years, step-up
coupon schedules, and amortizing principal with a declining notional that
every subsequent coupon is computed on.

---

## Input format

`termsheets.csv`, with columns addressed **by name**, so order does not matter;
unknown columns are ignored.

| Column | Required | Notes |
|---|---|---|
| `id` | yes | unique instrument identifier |
| `issue_date`, `maturity_date` | yes | ISO-8601 `YYYY-MM-DD` |
| `coupon_rate` | yes | **decimal fraction**: 8% is `0.08`, not `8` |
| `frequency` | yes | `ZERO`, `ANNUAL`, `SEMI_ANNUAL`, `QUARTERLY`, `MONTHLY` |
| `day_count` | yes | see conventions above |
| `face_value` | yes | redemption amount |
| `first_coupon_date` | no | front stub |
| `penultimate_coupon_date` | no | back stub |
| `business_day_convention` | no | default `NONE` |
| `end_of_month` | no | default `false` |
| `stub_discounting` | no | `COMPOUNDED` (default) or `SIMPLE` |

`stub_discounting` selects how the fractional first period is discounted.
`COMPOUNDED` is the textbook form, `(1 + y/m)^-w`, and is what most markets
quote. `SIMPLE` is the US Treasury auction convention of 31 CFR Part 356
Appendix B, which gives the stub simple interest, `1 / (1 + w·y/m)`, and
compounds only whole periods. The two agree exactly on a coupon date and
differ by a few tenths of a basis point of price in between, which is why
a par-value check cannot distinguish them. `AppendixBTest` pins the `SIMPLE`
path against ten prices Treasury itself published at auction.

`marketdata.csv`, with `bond_id`, `quote_type` (`YIELD` or `CLEAN_PRICE`),
`quote_value`. Yields are decimal fractions; clean prices are per 100 of face.

Percent-versus-decimal is the most common ingestion error in rates systems, so
the loader insists rather than guesses.

Three optional files extend the portfolio beyond plain bullet bonds. All are
joined on `bond_id`, and a row naming an instrument that is not in the
portfolio fails the load: the comfortable failure mode is to ignore the orphan row and price a
step-up note as a plain bond with nothing in the output to say so.

```sh
java -jar target/bond-engine-1.0.0.jar   --termsheets <csv> --marketdata <csv> --valuation-date <YYYY-MM-DD>   [--coupon-schedule <csv>] [--amortization <csv>] [--elasticity <csv>]   [--out <dir>]
```

| File | Columns | Notes |
|---|---|---|
| `coupon-schedule.csv` | `bond_id`, `start_date`, `end_date`, `rate` | step-up steps; must be contiguous and span issue to maturity |
| `amortization.csv` | `bond_id`, `date`, `principal_fraction` | fractions of original face; must sum to exactly 1.0, last date is maturity |
| `elasticity.csv` | `bond_id`, `demand_model`, `price_elasticity_of_demand`, `baseline_demand_volume` | demand curve for revenue analysis |

Row order in either file does not matter. `rate` and `principal_fraction` are
decimal fractions, consistent with `coupon_rate`.

Curve files are read by `CurveCsvLoader`, which needs `currency`,
`tenor_years`, `yield_pct` and `date`. Here `yield_pct` is in percent as
published, so the 5-year G-Sec at 7.18% appears as `7.180`; the column names
are what say so. Extra vendor columns such as `source` or `fred_series` are
ignored, so CCIL and FRED files load unedited. Observations more than a week
apart are refused, because averaging those into one term structure produces a
curve that never existed.

---

## Demand and revenue analysis

`elasticity.csv` turns a point elasticity into a demand curve, so the engine
can report revenue at the offer price and whether a revenue-maximising price
exists.

`price_elasticity_of_demand` is required to be **negative**, the published
convention: demand falls as price rises. A positive value is refused rather
than silently read as a magnitude. `baseline_demand_volume` is the volume
expected at the reference price, and the reference price used is the
instrument's own valued clean price, so the curve is anchored to the valuation
rather than to a hardcoded par.

`demand_model` is required, with no default, because a single elasticity and a
single volume pin one point and one slope but not a curve:

| Model | Form | Revenue behaviour |
|---|---|---|
| `CONSTANT_ELASTICITY` | `q = A·p^(−e)` | revenue goes as `p^(1−e)`, strictly monotone, so there is **no interior optimum**; reported as `null` |
| `LINEAR` | `q = a − b·p` | interior maximum at `p* = p₀(1+e)/(2e)` |

The two calibrations agree at the reference point and diverge away from it, so
defaulting the model would be a quiet choice of answer. Where an interior
optimum exists it is located by golden-section search on the fitted curve,
which is model-agnostic, and cross-checked against the linear closed form.
Because the maximum is smooth, derivative-free search resolves it only to about
sqrt(machine epsilon) relatively; the test asserts 1e-5, not 1e-12, and says
why.

The elasticity reported in the output is **recomputed numerically from the
calibrated curve**, never echoed from the input, so a calibration error shows
up as a mismatch instead of being hidden.

Omitting `--elasticity` leaves `valuations.json` byte-identical: the `demand`
key is absent rather than present and empty, and the HTML report omits the
section rather than rendering an empty one.

## Output

- `out/valuations.json`: full valuations including cash-flow schedules, each
  flow carrying the coupon rate and outstanding notional that produced it, plus
  a `demand` array when `--elasticity` is supplied
- `out/report.html`: self-contained report with price/yield and demand curves,
  inline SVG, no JavaScript, no CDN

---

## Benchmarks

```sh
make bench          # JMH, separate module
```

JMH rather than a timing loop: it forks a fresh JVM per benchmark, runs warmup
iterations so measurements reflect C2-compiled code, and uses `Blackhole` so
the optimiser cannot delete unread work. The CLI also prints an indicative
throughput figure, labelled as such; the numbers quoted in `SUBMISSION.md` come
from JMH.
