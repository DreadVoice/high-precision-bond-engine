# Benchmark runs against supplied instruments

Six instruments across two settlement dates, plus the supplied G-Sec and US
Treasury curve files. No market quotes were supplied with the term sheets, so
the yields stated below were used; the invariants hold at any yield.

## Run 1: four instruments, settlement 2026-12-07

```sh
java -jar target/bond-engine-1.0.0.jar \
  --termsheets tests/resources/benchmark/termsheets.csv \
  --marketdata tests/resources/benchmark/marketdata.csv \
  --coupon-schedule tests/resources/benchmark/coupon-schedule.csv \
  --amortization tests/resources/benchmark/amortization.csv \
  --valuation-date 2026-12-07 --out out/benchmark
```

| Instrument | Clean | Accrued | Dirty | YTM % | Mac.Dur | Mod.Dur | DV01 | Convexity | WAL |
|---|---|---|---|---|---|---|---|---|---|
| `INE002A08534` Reliance 7.75% 2028 | 99.791674 | 0.470994 | 100.262668 | 7.9000 | 1.3839 | 1.3313 | 0.013348 | 2.4528 | 1.4392 |
| `IN0020220151` GoI 7.26% GS 2033 | 100.674766 | 2.440167 | 103.114933 | 7.1200 | 4.9639 | 4.7932 | 0.049425 | 28.7710 | 6.1639 |
| `INE115A07QW1` Zero-coupon 2027 | 96.834883 | 0.000000 | 96.834883 | 6.8000 | 0.4889 | 0.4578 | 0.004433 | 0.6382 | 0.4889 |
| `INE238A08468` Axis Bank Tier-II step-up amortizer | 99.652620 | 1.276630 | 100.929251 | 8.8500 | 1.4770 | 1.4451 | 0.014585 | 2.7474 | 1.5924 |

## Run 2: two PSU bonds, settlement 2026-12-04

```sh
java -jar target/bond-engine-1.0.0.jar \
  --termsheets tests/resources/benchmark/psu-termsheets.csv \
  --marketdata tests/resources/benchmark/psu-marketdata.csv \
  --valuation-date 2026-12-04 --out out/psu
```

Both are annual-pay ACT/365 with roughly 3.9 years to run, priced at the
supplied 5-year CCIL benchmark of 7.18%.

| Instrument | Clean | Accrued | Dirty | YTM % | Mac.Dur | Mod.Dur | DV01 | Convexity | WAL |
|---|---|---|---|---|---|---|---|---|---|
| `INE134E07570` PFC 7.52% 2030 (tax-free) | 101.084595 | 0.988932 | 102.073526 | 7.1800 | 3.4706 | 3.2381 | 0.033052 | 14.1898 | 3.8685 |
| `INE020B07HN5` REC 7.00% 2030 | 99.385689 | 0.556164 | 99.941854 | 7.1800 | 3.5436 | 3.3062 | 0.033043 | 14.6702 | 3.9205 |

The pair is a clean controlled comparison: same yield, same day count, same
frequency, same tenor to within three weeks, differing only in coupon and
business-day convention. The 7.52% issue prices above par and the 7.00% issue
below it, as it must.

### Priced off the CCIL G-Sec curve instead of a single yield

The supplied curve file loads unedited, source column and all. Discounting each
cash flow at the log-linearly interpolated zero rate for its own payment date,
rather than at one flat yield:

| Instrument | Dirty (flat 7.18%) | Dirty (G-Sec curve) | Difference |
|---|---|---|---|
| `INE134E07570` PFC 7.52% 2030 | 102.073526 | 101.540286 | -0.533240 |
| `INE020B07HN5` REC 7.00% 2030 | 99.941854 | 99.390029 | -0.551825 |

Both curve prices are lower, and the reason is worth stating because it is the
kind of thing that gets mistaken for a bug. The curve's zero rates are
continuously compounded, so the roughly 7.10% it implies at this tenor is a
higher annual-equivalent rate than the quoted 7.18% annual yield. A half-point
on a 1,000 face is not rounding, which is why the engine keeps the two pricing
paths behind separate entry points rather than treating a yield as a one-pillar
curve.

The US Treasury file is loaded and asserted on too, in `CurveCsvLoaderTest`.
Its two tenors are observed five days apart, which the loader tolerates and
reports via `earliestObservation`; observations more than a week apart are
refused, since averaging those into one term structure produces a curve that
never existed.

Prices are per 100 of face value. All runtime invariants passed on both runs:
`clean + accrued == dirty`, price/yield round-trip under 1e-9, price strictly
decreasing in yield.

## Independent verification

Every figure above was reproduced by a **from-scratch calculation that shares no
code with the engine**: its own backward schedule generation, its own weekend
adjustment, its own day counts, its own discounting. This avoids the failure
mode where an implementation is only ever checked against itself, which is
precisely the property a systematic error preserves. All values match to every
displayed decimal, and the PSU figures are pinned as assertions in
`tests/java/com/yubi/bondengine/pricing/PsuBenchmarkTest.java`.

| Check | Derivation | Both agree |
|---|---|---|
| Reliance accrued | ACT/365F, 22 of 181 days elapsed; `3.875 x 22/181` | `0.470994` |
| Reliance dirty | 3 remaining coupons, exponents `0.878453, 1.878453, 2.878453` at `g = 1.0395` | `100.262668` |
| GoI accrued | 30E/360, elapsed `121/360`, period `180/360`; `3.63 x 121/180` | `2.440167` |
| GoI dirty | 13 remaining coupons | `103.114933` |
| Zero-coupon price | ACT/360, `176/360 = 0.488889` years; `100 x 1.068^-0.488889` | `96.834883` |
| Zero-coupon duration | equals time to maturity by construction | `0.488889` |
| PFC accrued | ACT/365, 48 days from 2026-10-17; `7.52 x 48/365` | `0.988932` |
| REC accrued | ACT/365, 29 days from 2026-11-05; `7.00 x 29/365` | `0.556164` |
| PFC curve dirty | each flow at `exp(logDf)` interpolated between the 2y and 5y pillars | `101.540286` |
| Axis dirty | 9 flows, two coupon rates, notional halving after 2028-01-10 | `100.929251` |

Worth noting on the Reliance bond: its `MODIFIED_FOLLOWING` convention does
shift payment dates, but under street-convention yield pricing the discount
exponents are counted in coupon periods, so adjustment does not move the price.
It does move a curve-discounted price, which is why the engine keeps accrual and
payment dates separate.

## Gap closed: `INE238A08468` (Axis Bank Tier-II)

This instrument was labelled a "Step-Up / Amortizing Test" and it is exactly
that. The first run of this benchmark could not represent it at all: `TermSheet`
held a single scalar `couponRate` and `CashFlowBuilder` assumed principal repaid
entirely in the final period, with every coupon computed on full face value.
Both are now implemented.

`CouponSchedule` and `AmortizationSchedule` are sealed interfaces, so a plain
fixed-rate bullet bond, a step-up note and an amortizing issue are one shape of
data rather than three code paths, and the compiler proves every dispatch over
them is exhaustive. The resulting schedule:

| Accrual period | Rate | Outstanding notional | Coupon | Principal |
|---|---|---|---|---|
| 2026-10-10 to 2027-01-10 | 8.10% | 1,000,000 | 20,250.00 | 0 |
| 2027-01-10 to 2027-04-10 | 8.65% | 1,000,000 | 21,625.00 | 0 |
| 2027-04-10 to 2027-07-10 | 8.65% | 1,000,000 | 21,625.00 | 0 |
| 2027-07-10 to 2027-10-10 | 8.65% | 1,000,000 | 21,625.00 | 0 |
| 2027-10-10 to 2028-01-10 | 8.65% | 1,000,000 | 21,625.00 | 500,000 |
| 2028-01-10 to 2028-04-10 | 8.65% | 500,000 | 10,812.50 | 0 |
| 2028-04-10 to 2028-07-10 | 8.65% | 500,000 | 10,812.50 | 0 |
| 2028-07-10 to 2028-10-10 | 8.65% | 500,000 | 10,812.50 | 0 |
| 2028-10-10 to 2029-01-10 | 8.65% | 500,000 | 10,812.50 | 500,000 |

The rate steps on 2027-01-10 and nowhere else. The notional halves after the
2028-01-10 repayment and every subsequent coupon halves with it. Principal sums
to face value exactly. Weighted-average life falls to 1.5924 years against the
2.0924 the same bond would have as a bullet, and modified duration falls from
1.8786 to 1.4451, which is the whole economic point of an amortizing structure.

The invariants added with the feature, each asserted in
`StepUpAmortizingTest` and `ScheduleValidationTest`:

- A single-step fixed schedule with no amortization reproduces the scalar-rate
  bullet path bit for bit. This is the regression guard on the refactor: any
  other outcome means the generalisation silently moved every existing
  valuation.
- Par generalises to amortizing debt. An instrument paying its own discount
  rate on whatever notional is outstanding prices at exactly 100, whatever the
  repayment schedule looks like. This is a closed-form fact about the
  arithmetic rather than a tolerance-matching exercise, so it pins the
  declining-balance logic in a way that comparing against hand-computed cash
  flows cannot.
- Repayment fractions sum to exactly 1.0, dates strictly increase, the final
  tranche falls on the maturity date, and every repayment date falls on a coupon
  schedule date. Each of these describes a file a counterparty could plausibly
  send that is arithmetically harmless and silently wrong.
- A coupon schedule must span issue to maturity with no gaps between steps, and
  every coupon can be recomputed from the rate and notional printed on its own
  output row.

Each of these refusals names the offending value, because a file that loads and
prices slightly wrong is worse than one that does not load.

## Demand and revenue analysis on the supplied instruments

Run with `--elasticity tests/resources/benchmark/elasticity.csv`. The reference
price for each curve is the instrument's own valued clean price from Run 1, so
the calibration is anchored to the valuation and not to par.

| Instrument | Offer | Elasticity | Revenue at offer | Revenue-maximising price |
|---|---|---|---|---|
| `INE002A08534` | 99.791674 | 1.4500 | 4,989,583,697 | none, monotone |
| `IN0020220151` | 100.674766 | 0.8500 | 251,686,915,055 | none, monotone |
| `INE115A07QW1` | 96.834883 | 1.9000 | 968,348,830 | none, monotone |
| `INE238A08468` | 99.652620 | 2.1000 | 1,494,789,302 | none, monotone |

Every row says "none, monotone", and that is the result rather than a missing
feature. The supplied data gives a point elasticity and a volume and nothing
else, which under the constant-elasticity reading makes revenue proportional to
`p^(1-e)`: strictly monotone, with no interior maximum anywhere. Reporting a
price here would mean reporting a search bracket bound, which an earlier version
of the JSON writer did, quoting 49.4157730478 for an instrument whose revenue
function has no turning point. It now emits `null` alongside
`interiorRevenueOptimum: false`.

The elasticity column is recomputed from the calibrated curve, not echoed, and
matches the input to all four displayed decimals, which is the check that the
calibration is right.

### Why the model column changes the answer

Reading the same four rows as linear demand instead, calibrated to the same
point and the same slope:

| Instrument | Elasticity | Linear `p*` | Revenue at `p*` | Revenue at offer |
|---|---|---|---|---|
| `INE002A08534` | 1.45 | 84.306759 | 5,163,788,993 | 4,989,583,700 |
| `IN0020220151` | 0.85 | 109.557834 | 253,352,490,173 | 251,686,915,000 |
| `INE115A07QW1` | 1.90 | 73.900305 | 1,071,554,429 | 968,348,830 |
| `INE238A08468` | 2.10 | 73.553124 | 1,710,110,140 | 1,494,789,300 |

Both readings fit the supplied point exactly, and they disagree by 15 to 26
points of price about where revenue peaks. `IN0020220151` is the clearest case:
it is inelastic at 0.85, so the linear reading says raise the price toward
109.56, while the constant-elasticity reading says raise it without limit. This
is why `demand_model` is a required column: defaulting it would be choosing one
of these answers on the counterparty's behalf without saying so.

The sample portfolio (`tests/resources/sample/elasticity.csv`) exercises the
other branch, mixing both models, and the golden-section search is asserted
against the closed form `p* = p0(1+e)/(2e)` to 1e-5. That tolerance is not
slack: the maximum is smooth, so its second derivative vanishes there and a
derivative-free search on a `double` objective cannot resolve the argmax better
than about sqrt(machine epsilon) relatively, whatever the iteration count.

## JMH throughput benchmarks

Measured on JDK 26 (build 26+35-2893), 16 logical processors, Windows 11, with
each fork pinned to a fixed 512MB heap. Two forks per configuration, three
warmup and five measurement iterations of two seconds each, `Blackhole` on every
result. Raw output in `benchmarks/jmh-result.json`.

```sh
make bench          # or: cd benchmarks && mvn package && java -jar target/benchmarks.jar
```

Portfolios are randomly generated from a fixed seed (42), semi-annual ACT/ACT,
maturities spread from six months to twenty-five years, which averages 26 to 33
cash flows per bond rather than the 8 in the sample portfolio. Per-bond figures
are therefore not comparable with the indicative number the CLI prints on the
sample data; per-cash-flow figures are.

| Benchmark | Bonds | Cash flows | ops/s | Error | Bond valuations/s | ns per bond | ns per cash flow |
|---|---|---|---|---|---|---|---|
| `batchVectorised` | 10 | 333 | 325,211.9 | 66.2% | 3,252,119 | 307.5 | 9.23 |
| `batchVectorised` | 1,000 | 26,128 | 4,139.1 | 62.4% | 4,139,141 | 241.6 | 9.25 |
| `batchVectorised` | 100,000 | 2,638,638 | 60.5 | 16.1% | 6,053,700 | 165.2 | 6.26 |
| `perBondReference` | 10 | 333 | 25,637.8 | 10.3% | 256,378 | 3,900.5 | 117.13 |
| `perBondReference` | 1,000 | 26,128 | 549.5 | 53.7% | 549,463 | 1,820.0 | 69.66 |
| `perBondReference` | 100,000 | 2,638,638 | 6.2 | 34.2% | 624,700 | 1,600.8 | 60.67 |

Headline figure: **6.05M bond valuations per second** on a 100,000-bond
portfolio of 2.64M cash flows, at **6.26ns per discounted cash flow**, which is
**9.69x** the per-bond reference path.

### What the error bars mean

The small-portfolio scores carry 62 to 66 percent error and should not be
quoted as performance numbers. The cause is structural rather than mysterious:
at ten bonds one operation is three microseconds of work, so scheduler jitter
and nursery churn from the `double[n]` result array allocated per call dominate
the measurement. The 100,000-bond configuration does 16 milliseconds of work per
operation and lands at 16 percent, which is the only configuration here worth
drawing a conclusion from. Reporting all three with their intervals is more
useful than reporting the flattering one without.

### Vectorised against reference

The speedup is not constant across portfolio size (12.68x, 7.53x, 9.69x), and
the reason is in the last column rather than in the vectorised path. The
reference path regenerates each bond's schedule on every call, which costs
117ns per cash flow at ten bonds and amortises down to 61ns at 100,000 as the
JIT warms. The vectorised path does that work once in `BondBatch.of` and then
scans flat arrays.

### The memory-bandwidth wall is not where section 7 of the write-up expected

Per-cash-flow cost was predicted to degrade once the cash-flow arrays stopped
fitting in cache. At 100,000 bonds the two `double[]` arrays total roughly 42MB,
far past any L3, and the cost per cash flow did not degrade: it *improved*, from
9.25ns at 26 thousand flows to 6.26ns at 2.64 million. The sequential scan is
evidently prefetching well enough that bandwidth is not yet the binding
constraint, and the smaller configurations were paying per-call overhead that
the large one amortises away.

So the honest statement is that the bandwidth wall sits above this scale, not at
it. The remediations listed in the write-up (cache-resident blocking, the Vector
API, parallelising across bonds) remain the right ordered list for when it does
bind, but nothing measured here establishes that they are needed yet. The
write-up has been corrected to say so.

### Yield solve latency

| Benchmark | Reported | Error |
|---|---|---|
| `yieldFromPrice` | 5.600 us | 5.5% |
| `yieldFromPrice` | 5.938 us | 7.8% |
| `yieldFromPrice` | 5.939 us | 15.9% |

All three configurations invert the same instrument, a 24-year semi-annual bond
with 49 remaining cash flows, since the benchmark prices `portfolio.get(0)` and
the seed is fixed; the three rows are effectively independent repeats, which is
why they agree to within six percent where the batch figures do not.

Roughly six microseconds for a Newton inversion of 49 cash flows is dominated
not by the three to four iterations but by `CashFlowBuilder.build`, which
regenerates the schedule on entry. That is the same O(periods) per bond per
settlement cost identified in the write-up's scalability section, and it is the
one concrete caching opportunity the measurements point at.

## Container verification

Measured in WSL2 Ubuntu, Docker 29.1.3:

| Scenario | Time |
|---|---|
| Cold build (`--no-cache`), base images present | 50s |
| Fully cold: base images removed, builder cache pruned | 53s |
| Container run | 1s |
| **Fully cold total** | **54s** (mandate: 180s) |

Final image 457MB. Container output is identical to the host run, including
`GOI-8-2029` pricing to exactly `100.000000`: the par invariant holds across
build environments, which is the point of pinning the toolchain.

### Re-timed after the elasticity work

The first re-measurement after adding `--elasticity` to the image's `CMD` came
back at 85s, well outside the 50-54s spread above. I attributed that to the
`.mvn/maven.config` added for registry rate limiting, on the theory that the
resolver now retries with backoff instead of failing fast. **That attribution
was wrong**, and timing it settled the question.

Seven cold builds, `--no-cache`, base images present, Docker 29.1.3 on WSL2
Ubuntu. Variant A is the Dockerfile as committed; variant B is byte-identical
except that `COPY .mvn/ ./.mvn/` is removed, so the resolver runs on its stock
retry settings:

| Run | Variant | Build | Run | Total |
|---|---|---|---|---|
| A1 | with `.mvn` | 115s | 1s | **116s** |
| A2 | with `.mvn` | 90s | 1s | **91s** |
| A3 | with `.mvn` | 78s | 1s | **79s** |
| A4 | with `.mvn` | 77s | 1s | **78s** |
| B1 | without | 79s | 1s | **80s** |
| B2 | without | 76s | 1s | **77s** |
| B3 | without | 79s | 1s | **80s** |

The config makes no measurable difference: 78-79s with it against 77-80s
without, which is inside the run-to-run noise. The two slow runs are the first
two of the series, not the two that carry the config.

Where the time actually goes, measured by building a Dockerfile truncated
immediately after `dependency:go-offline`:

| Step | Time |
|---|---|
| `dependency:go-offline` (deps-only build) | 73s, 70s |
| Compile, package, runtime stage, image assembly | the remaining 6-9s |

So roughly 90% of a cold build is Maven resolving and downloading the plugin and
dependency tree over the network, and almost none of it is this project's code.
That is also why the figure moves: it tracks network conditions on the day, and
the earlier 50-54s measurements are not reproducible on the current machine
state. Nothing in the project got slower.

**The figure quoted in the write-up is therefore 77-121s**, the full observed
range across eight cold builds including the slow first runs and the pinned
build below, rather than the best run or the old 52s. The margin to the 180s
mandate is about 1.5x at the worst observed run and 2.3x at the steady state.
The right remediation, if that margin ever mattered, is to vendor the
dependencies or warm a layer cache, not to touch the engine.

### Determinism across build environments

The golden test pins `valuations.json` against a recorded hash, but on one
machine only, so by itself it cannot distinguish a deterministic engine from a
consistent one. Three independent environments were run against the same inputs:

| Environment | OS | JDK | `valuations.json` sha256 |
|---|---|---|---|
| Host | Windows 11 | 26 (build 26+35-2893) | `17048af8...2ab2badb` |
| Container | Linux (Temurin base) | 21.0.13.1+2 | `17048af8...2ab2badb` |
| WSL2, native | Ubuntu 26.04 | 21.0.13.1+2 | `17048af8...2ab2badb` |

All three produce
`17048af8850c920d681069a2da9b49ea520211859bc31c22ec781aec2ab2badb`, the golden
hash: byte-identical output across two operating systems and two JDK major
versions. That is the claim the single-machine golden test cannot make on its
own, and it is what the single-threaded float reductions and the explicit
valuation date are for.

### Entry points verified

The three documented entry points had never all been exercised on one machine,
because the Windows host has the JDK but no `make`, and WSL had `make` but no
JDK. With a Temurin 21 and Maven 3.9.16 installed under `$HOME/.local` in WSL
(no root needed), all of them now run end to end:

| Entry point | Environment | Result |
|---|---|---|
| `make run` | WSL2, GNU Make 4.4.1 | prices 7 instruments, golden hash |
| `make test` | WSL2 | 172 tests pass |
| `make clean`, and 10 targets under `make -n` | WSL2 | all parse and run |
| `./run.sh` | WSL2 | golden hash |
| `.\run.ps1` | Windows host | prices 7 instruments |
| `java -jar` direct | Windows host, container | golden hash |

One thing this does *not* prove: `run.sh` and `test.sh` show as mode 777 under
WSL because `/mnt/d` is a DrvFs mount that reports every file that way, so the
listing says nothing about the recorded git mode. The executable bit set by
`git update-index --chmod=+x` is proved only by CI checking the tree out on a
clean Ubuntu runner, which is what caught the original exit 126.

### Base images pinned by digest

Both `FROM` lines originally named mutable tags, `maven:3.9.9-eclipse-temurin-21`
and `eclipse-temurin:21-jre`. A tag is a moving pointer, so the same Dockerfile
could build against a different JDK patch next week while the write-up claimed a
reproducible toolchain. Both are now pinned to the digest they resolved to, with
the tag kept alongside for readability:

| Stage | Tag | Digest |
|---|---|---|
| build | `maven:3.9.9-eclipse-temurin-21` | `sha256:3a4ab3276a087bf276f79cae96b1af04f53731bec53fb2e651aca79e4b10211e` |
| runtime | `eclipse-temurin:21-jre` | `sha256:6685f53f44eb3e4878625c6995e05384066e9d400df2eb18fcc7888740492ec7` |

Verified by a cold `--no-cache` build against the pinned Dockerfile: the runtime
reports Temurin 21.0.13.1+2 and `valuations.json` still hashes to
`17048af8850c920d681069a2da9b49ea520211859bc31c22ec781aec2ab2badb`, the golden
hash. That build took 121s, again the first of a series and again consistent with
the network-bound picture above rather than with anything the pinning changed.

Note that a re-pull on a slower network would add to the 53s figure, and
`./run.sh` (no container) remains the documented primary entry point. Its own
timing is split by cache state in the next section, because the single figure
the write-up used to quote was measured on a warm Maven cache and understated
what a fresh clone pays.

## Host build, warm against cold Maven cache

The write-up originally quoted 3.8s end-to-end, which was an incremental build;
that was corrected to 6.6-7.5s from `mvn clean`. Both figures were measured
against this machine's populated `~/.m2`, so neither describes what a grader
cloning the repository experiences. Re-measured with `-Dmaven.repo.local`
pointed at an empty directory, which is what a fresh clone sees:

| Scenario | Runs | Time |
|---|---|---|
| `mvn clean package` + price, warm local repository | 2 | 7.9s, 8.0s |
| `mvn clean package` + price, empty local repository | 2 | **45.9s, 69.1s** |
| `mvn clean test` (full 172-test suite), empty local repository | 1 | **41.3s** |

A fresh clone therefore pays roughly 6 to 9 times the warm figure, and the
resolved local repository is 22MB. The spread between the two cold runs, 46s
against 69s for identical work, is the same network variance that dominates the
container builds; it is not measurement noise in the build itself.

That the cold full test suite (41.3s) came in under the cold package build
(69.1s) is not a contradiction. Both download the same 22MB, and which one looks
slower depends only on network conditions at the time, which is the point: at
this scale the figure measures the network, not the project. Compilation and the
172 tests together account for a few seconds of either number.

Re-verified after the step-up and amortization work: 52s for `docker build
--no-cache` plus run with base images already pulled, output identical to the
host. The CI job that enforces the 180s budget passes; the job that failed was
the test job, for an unrelated reason recorded in the write-up's audit log.
