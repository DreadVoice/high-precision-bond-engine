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

Without GNU Make, which Windows does not ship, the container route is two
commands. `docker run` on its own will not do: it needs the image, and the
image has to be built first.

```sh
docker build -t yubi-bond-engine:1.0.0 .
docker run --rm yubi-bond-engine:1.0.0
```

Measured end to end against the 3-minute mandate: **6.6 to 8.0s** from
`mvn clean` with a populated Maven cache and **46 to 69s** with an empty one,
which is what a fresh clone pays. That is the mandate path, and it needs no
container.

The container route is **122 to 140s** genuinely cold, measured on a builder
with an empty content store so the 88.1MB base image really is pulled, against
the 180-second mandate. That is a margin of 40 to 58s. It is **39s** for
anyone whose base image is already local. Of the cold figure, 108s is bytes on
the wire, so the mandate here needs about **0.76 MB/s** sustained and this link
measured 1.00 to 1.14 MB/s: a link a third slower would miss it, and no change
to this project would help, because a JDK has to arrive before any of this code
can compile. On a 100 Mbit/s link the same cold start is about 35s.

On a slow link it can also fail rather than merely be slow, since a long pull
may outlive Docker Hub's anonymous token. If that happens, use the native path
above, which needs no registry at all. `make verify-timing` times a cold
`docker build --no-cache` plus run and fails if it exceeds 180 seconds, though
note that a `--no-cache` build is not by itself a cold one. Figures, method and
two retracted earlier measurements are in `BENCHMARK.md`.

The full test suite is a separate command, deliberately:

```sh
./test.sh           # or: make test   (300 tests)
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
├── Dockerfile                 multi-stage, one base pinned by digest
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
marketdata.csv ──────┘                            │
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
| Coupon equal to yield prices to par on a coupon date, under every convention, worst case **1.3e-13** | `BondPricerInvariantTest.parPricingIsExact` (asserts 1e-12) |
| `dirty == clean + accrued`, to 1e-12 | `PricingResult.assertPriceIdentity`, tested across a full period |
| Price is **strictly** decreasing in yield, no exceptions | `priceStrictlyDecreasingInYield` (600 points) |
| `yield(price(y)) == y` to 1e-10 | `roundTripParity` (400 randomised instruments, fixed seed) |
| Convexity strictly positive, and modified < Macaulay duration **for positive yields** | `convexityPositive` |
| Analytic duration matches a central finite difference | `RiskMeasuresTest` |
| DV01 and convexity jointly reproduce an actual 1bp reprice to second order | `dv01AndConvexityReproduceOneBasisPointMove` |
| Vectorised batch path matches the per-bond reference to 1e-12 | `BatchPricerTest` (250 randomised bonds) |
| Parallel repricing is **bit-identical** to serial, not merely close | `parallelIsBitIdenticalToSerial` (1248 instruments, raw bit patterns) |
| Pricing across threads yields the identical result record | `parallelValuationReproducesSerialResults` |
| A flat curve and the single yield implied by its own price agree to 1e-9 | `flatCurveCollapsesToASingleYield` |
| Optional output sections never perturb the default document | `CurveValuationOutputTest.defaultJsonIsUnchanged` |
| Discount factors strictly decreasing on every curve tested, so forward rates stay positive | `ZeroCurveTest`, `CurveCsvLoaderTest` |
| Par generalises to amortizing debt: paying the discount rate on the outstanding balance prices to par | `StepUpAmortizingTest.parHoldsForAmortizingBond` |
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
exponents are exactly 1, 2, 3, … and par holds to about ten ulps: the worst
case across all ten convention and frequency combinations tested is 1.3e-13,
which is the rounding floor of summing sixty `Math.pow` terms rather than a
convention error. Earlier revisions of this file called that "bit-exact",
which it is not.

**Validation lives in constructors.** `TermSheet` is a record that validates in
its compact constructor, so "a TermSheet exists" means "a TermSheet is
consistent". A class of edge cases becomes a type-level guarantee instead of a
runtime check that might not fire.

**Determinism is a design constraint, not a side effect.** The valuation date is
always an explicit argument; no float reduction is parallelised, because
floating-point addition is not associative; every map on an output path is
insertion-ordered; every number is formatted with `Locale.ROOT`.

**`double` throughout, `BigDecimal` only at the boundary.** The name of the
problem is high precision, so this choice needs evidence rather than a
preference, and the evidence is external to this repository.

An agent denied access to this codebase, working only from public sources and
an output schema, wrote an independent Python pricer and ran it over 59 real
Treasuries from TreasuryDirect. Agreement on all eight metrics was within
**5e-9**, which is the rounding floor of the 8-decimal output format rather
than a measured disagreement. Separately, the engine reproduces **ten US
Treasury auction prices** from the yields Treasury published at those same
auctions, to better than **1e-6 per 100** (`AppendixBTest`, and the table in
`BENCHMARK.md`).

Neither number came from this code. Both are three to four orders of magnitude
finer than the smallest economically meaningful quantity in the problem, which
is 1e-6 per 100 of face, or one hundredth of a rupee on a crore. `double`
carries 15 to 17 significant decimal digits and the deepest accumulation here
is a few hundred terms, so the error budget was never close to binding.

What `BigDecimal` would cost is concrete: boxed arithmetic on every cash flow,
which forfeits the struct-of-arrays scan and the 8.39x margin over the
per-bond reference path. What it would buy is decimal-exact intermediate
rounding, which no invariant in this engine requires, because rounding happens
once at the presentation boundary. Tolerances are declared (1e-10 on round-trip
parity, 1e-12 on the price identity) and asserted rather than hoped for, and
the determinism claim is enforced by a golden SHA-256 over the whole output.

**Stubs are flagged structurally, and measured against a quasi-coupon
period.** Odd periods pay a prorated coupon. Detecting them by comparing
period lengths is unreliable under conventions whose regular periods are not
exactly `1/frequency` long, so `ScheduleGenerator` marks them explicitly.

Flagging them is only half of it. ICMA Rule 251 measures a period-relative
day count against the **notional period the frequency would have produced**,
not against the odd period itself, and a long odd period is decomposed across
several such periods. Measuring a stub against its own bounds makes ACT/ACT
ISMA return identically `1/frequency`, so the stub pays a **full regular
coupon**: on the 77-day final period of the sample's `STUB-BACK-2032` that was
41.25 per 1000 where Rule 251 gives 17.26, an error of 139%. `AccrualPeriod`
therefore carries the notional bounds alongside the accrual window, and
`CashFlowBuilder` advances the discount exponent by a stub's measured length
in notional periods rather than by a whole one. Regular periods still advance
by an integer, so the par invariant keeps its full precision.

**The invariant suite could not have caught that, and the reason generalises.**
Every invariant in the table above is a self-consistency property: par at
coupon equals yield, `dirty == clean + accrued`, monotonicity, round-trip
parity, batch equals reference, parallel equals serial, the golden hash. All of
them hold perfectly while a stub coupon is wrong, because a wrong coupon is
still consistently discounted. The 1248-instrument stress portfolio exercised
the path without asserting the amount, so more coverage of the same kind added
nothing. And the external corpus was US Treasuries, which are semi-annual and
never exercise a notional period at all, which is exactly why agreement to
5e-9 across 59 instruments did not generalise to this convention.

The remedy is not more invariants. It is a small number of **externally
anchored fixtures, chosen to fall outside the conventions already covered**.
`IcmaStubConventionTest` pins the stub coupon Spain's Tesoro published for
ES0000012S22, 1.397260% of face, and the accrued interest the Bundesbank's
published prices imply for DE000BU2Z072, whose 401-day first period exercises
the long-period decomposition. Neither number is derivable from this
repository, and either one would have failed the day the defect was written.

**GraalVM native-image was evaluated and rejected.** Peak throughput on the hot
valuation loop depends on C2's profile-guided inlining and loop unrolling,
which AOT forfeits; and native-image build time alone violates the 3-minute
constraint. Startup latency, the thing AOT optimises, is irrelevant to a batch
workload.

---

## Supported conventions

**Day counts:** ACT/360, ACT/365F, 30/360 (Bond Basis, ISDA 4.16(f)), 30/360 US
(SIA, with both end-of-February rules), 30E/360 (Eurobond), ACT/ACT ISMA.

**Frequencies:** zero-coupon, annual, semi-annual, quarterly, monthly. The
integer coupons-per-year aliases are accepted too, so `frequency = 2` loads
as semi-annual and `0` as zero-coupon, which is what vendor extracts tend to
carry.

**Roll conventions:** none, following, modified following, preceding, with an
injectable holiday calendar. No holiday table is hardcoded, because a baked-in
calendar would be exactly the kind of over-fitted lookup the challenge
disqualifies.

The honest limitation, which this file used to omit: there is also no CLI flag
that supplies one, so from the documented entry point every run uses
`HolidayCalendar.weekendsOnly()`. A bond maturing
on a weekday market holiday therefore prints a payment date on that holiday.
Discount exponents come from unadjusted accrual dates, so no price moves, but
the payment dates in `valuations.json` are wrong for that case. The calendar
is a constructor argument on the library path; wiring it to a flag needs a
holiday file format, which is a design decision rather than an oversight, and
it is not done.

**Irregular structures:** front stubs (explicit or implicit), back stubs,
end-of-month rolls including February in leap and non-leap years, step-up
coupon schedules, and amortizing principal with a declining notional that
every subsequent coupon is computed on.

---

## Input format

`termsheets.csv`, with columns addressed **by name**, so order does not matter;
unknown columns are ignored.

Three tolerances worth stating, because they decide whether a file loads at
all. A trailing comma is harmless, on a data row or on the header, which
matters because Excel and pandas both emit one. A row with fewer cells than
the header is read as though the absent ones were empty, since that is what
they mean when columns carry names; anything actually needed is still refused
by name, as `required column 'maturity_date' is missing or empty`. A UTF-8
byte-order mark is stripped, so an Excel export whose first column reads
`id` is not rejected for lacking one.

Refused, by contrast: a row carrying more non-empty values than the header
names columns, because the surplus belongs to no column and the usual cause is
a comma inside an unquoted field having shifted the row; and a quoted field
left unclosed at the end of a line, which would otherwise swallow the rest of
the row into one cell. Quoted fields are supported, with `""` for a literal
quote, so `"Govt of India, 5% 2030"` is one value.

| Column | Required | Notes |
|---|---|---|
| `id` | yes | unique instrument identifier |
| `issue_date`, `maturity_date` | yes | ISO-8601 `YYYY-MM-DD` |
| `coupon_rate` | yes | **decimal fraction**: 8% is `0.08`, not `8`. Must be at most 1.0. A rate of exactly 0 in this column requires `frequency = ZERO` |
| `frequency` | yes | `ZERO`, `ANNUAL`, `SEMI_ANNUAL`, `QUARTERLY`, `MONTHLY` |
| `day_count` | yes | see conventions above |
| `face_value` | yes | redemption amount |
| `first_coupon_date` | no | front stub |
| `penultimate_coupon_date` | no | back stub |
| `business_day_convention` | no | default `NONE` |
| `end_of_month` | no | default `false` |
| `stub_discounting` | no | `COMPOUNDED` (default) or `SIMPLE` |

That restriction is on the scalar column only, and it is narrower than an
earlier revision of this file claimed. A genuine 0% coupon bond with real
coupon dates, such as a 0% Bund, **is** expressible: give it a nominal rate in
`coupon_rate` and an all-zero `--coupon-schedule` covering its life in two or
more steps. That produces the real coupon dates, zero coupon amounts and the
correct period-space exponents, which is the whole point. The scalar column
rejects a bare 0 because a zero rate with no schedule is almost always a
missing field rather than a zero-coupon bond, and `Frequency.ZERO` says the
same thing unambiguously. The earlier text called this a limitation of the
engine; it is a limitation of one column with a documented way round it.

`stub_discounting` selects how the fractional first period is discounted.
`COMPOUNDED` is the textbook form, `(1 + y/m)^-w`, and is what most markets
quote. `SIMPLE` is the US Treasury auction convention of 31 CFR Part 356
Appendix B, which gives simple interest to the fractional part of the first
period, `1 / (1 + f·y/m)`, and compounds every whole period, including whole
periods inside a long odd one. The two agree exactly on a coupon date, which
is why a par-value check cannot distinguish them.

How far apart they get is set by the yield, not by the term. At a 5% yield
they differ by 0.0077 per 100, and a five-year and a thirty-year bond differ
by that same amount to six decimals; at 8% it is 0.019 per 100, or about 1.9
basis points of price. An earlier revision of this file called it a few tenths
of a basis point, which is true only near a 2% yield, and attributed the size
to maturity, which the measurement does not support. `AppendixBTest` pins the
`SIMPLE` path against ten prices Treasury itself published at auction.

`marketdata.csv`, with `bond_id`, `quote_type` (`YIELD` or `CLEAN_PRICE`),
`quote_value`. Yields are decimal fractions; clean prices are per 100 of face.

Percent-versus-decimal is the most common ingestion error in rates systems, so
the loader bounds the magnitudes rather than guessing: a coupon rate above
1.0, a yield quote above 1.0 in absolute value, or a clean price outside
[1, 1000] is rejected with the file, the line and the likely cause. A single
poisoned row in a thousand-bond file is the case that matters, because the
other 999 make the run look successful.

A quote file may name instruments the portfolio does not contain; the
optional files may not. The asymmetry is deliberate. One market-data export
covering a desk's whole universe is a normal way to price a subset of it,
whereas an orphan row in a coupon schedule or an amortization file means the
instrument it describes was meant to be in the portfolio and is missing. Every
instrument in the portfolio must still have a quote, and a run with a missing
quote fails rather than guessing.

Three optional files extend the portfolio beyond plain bullet bonds. All are
joined on `bond_id`, and a row naming an instrument that is not in the
portfolio fails the load: the comfortable failure mode is to ignore the orphan row and price a
step-up note as a plain bond with nothing in the output to say so.

```sh
java -jar target/bond-engine-1.0.0.jar   --termsheets <csv> --marketdata <csv> --valuation-date <YYYY-MM-DD>   [--coupon-schedule <csv>] [--amortization <csv>] [--elasticity <csv>]   [--curve <csv>] [--curve-currency <ccy>] [--parallel] [--out <dir>]
```

Every optional section of the output appears only when its input was supplied,
so a run without `--elasticity` or `--curve` produces byte-identical output to
one from before those options existed. `CurveValuationOutputTest` asserts that
directly rather than leaving it to the golden hash to notice.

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

The pillars are interpreted as **continuously compounded zero rates**:
`ZeroCurve` discounts with `exp(-r·t)` and interpolates linearly on log
discount factors. This matters when the input is a published **par** yield
curve, which most sovereign curves including the FRED Treasury series are. A
par yield is not a zero rate, and a zero rate quoted on an annual or
semi-annual basis is not a continuously compounded one, so feeding either
directly produces a curve that is self-consistent and still not the curve the
publisher meant. Bootstrap or convert first. The engine cannot detect the
difference, and the basis it reports against a single yield will absorb it
silently, which is why this paragraph exists rather than a warning at load
time.

---

## Curve-discounted valuation

A quoted yield discounts every flow at one rate. That is the market's quoting
convention, not a claim about the term structure. `--curve` discounts each flow
at the zero rate for its own tenor instead, and reports the disagreement:

```sh
java -jar target/bond-engine-1.0.0.jar \
  --termsheets tests/resources/sample/termsheets.csv \
  --marketdata tests/resources/sample/marketdata.csv \
  --curve tests/resources/sample/gsec-curve.csv \
  --valuation-date 2026-06-15
```

The difference is reported two ways, because two readers want it differently.
`basisPer100` is the price gap. `spreadBasisPoints` is the same gap expressed
as the parallel yield shift that would close it, obtained by inverting the
curve price back through the single-yield formula; positive means quoted cheap
to the curve. On the sample portfolio the 9.4% corporate prices about 349bp
cheap to the sovereign curve while the G-Secs sit within a few tens of basis
points, which is the shape a credit spread should have and is the sanity check
worth making on any curve output.

Interpolation is log-linear in discount-factor space rather than linear in
rates, which keeps implied forwards piecewise constant and preserves whatever
monotonicity the pillars already have. Linear interpolation on rates can
produce negative forwards between pillars, an arbitrage the engine should not
be able to express. It preserves monotonicity rather than creating it:
pillars that fall far enough in rate give discount factors above 1 that
increase with tenor, and the constructor accepts them, which is why the
invariant table says "on every curve tested" rather than "guaranteed". Outside the
pillar range the curve extrapolates flat in rate, inventing no curvature it
was not given.

Two limitations stated plainly. The engine has no per-instrument currency, so
one curve applies to the whole portfolio; when a curve file carries several
currencies the run fails and asks for `--curve-currency` rather than guessing.
And if the curve's as-of date is more than a week from the valuation date the
run warns on stderr and continues, because discounting a June valuation on a
November curve is a legitimate thing to ask for and an illegitimate thing to
do by accident. The curve's own date is written into every `curve` entry as
`curveAsOf`, so the output is auditable either way.

---

## Concurrency

Off by default, available with `--parallel`, and the distinction that matters
is between parallelising a reduction and parallelising a workload.

Summing one bond's discounted flows across threads would change the answer.
Floating-point addition is not associative, so the order of partial sums would
depend on the scheduler and the last bits of the price would vary run to run.
That reduction stays serial, permanently.

Pricing two different bonds on two threads changes nothing. They share no
state, neither reduction is split, and each result lands in its own slot of a
preallocated array, so output order is positional rather than arrival-ordered.
So `--parallel` is not a trade of determinism for speed, and the check is
cheap: the golden hash over `valuations.json` is identical with and without it.
Run it rather than taking this paragraph on trust.

```sh
./run.sh && sha256sum out/valuations.json
java -jar target/bond-engine-1.0.0.jar --parallel ... && sha256sum out/valuations.json
```

Whether it is faster depends entirely on the book. Seven instruments run about
twenty times **slower** under `--parallel`, because the fork-join barrier costs
more than the work it coordinates. 1248 instruments run about 7.8 times faster
on sixteen logical cores. The crossover is a property of the portfolio, not of
the engine, which is why the serial path remains the default and the choice is
the caller's. `--parallel --benchmark` re-asserts bit-identity against the
serial path at runtime and prints the measured speedup; `--parallel` alone
just prices, since both of those live in the throughput report. This file
previously described the self-check as unconditional, which it is not.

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
  a `demand` array when `--elasticity` is supplied and a `curve` array when
  `--curve` is
- `out/report.html`: self-contained interactive report. No CDN, no server, no
  build step. Every valuation is inlined as JSON in a script element, which is
  what lets the file be opened from disk: `fetch` is blocked on `file://`, so a
  report that loaded its data over HTTP would be the one thing here that could
  not simply be double-clicked. Click any row for that instrument'''s
  conventions, full-precision metrics, a price/yield curve and its cash flow
  schedule; sort by any column, filter by identifier, and deep-link to one
  instrument with `report.html#BOND-ID`.

  The script layer is progressive enhancement. Java writes the complete table
  and the static charts unconditionally, so with scripting disabled the file is
  exactly the report it was before any of this existed. What the browser is
  permitted to compute is narrow by design: the price/yield power sum, the
  simple-interest stub factor that Appendix B instruments need, and
  formatting. Re-deriving those prices with a plain power sum and no stub
  factor disagrees by about 1.4e-2 per 100 on a `SIMPLE` instrument, so the
  stub factor is named here rather than left to be discovered. Every discount exponent it uses was computed by this engine and
  emitted per cash flow, so no day count, roll or stub convention is ever
  reimplemented in JavaScript. `PayloadSufficiencyTest` runs that same sum over
  the emitted text and asserts it reproduces the engine'''s own price to 1e-8,
  which is what makes three lines of browser arithmetic reviewable rather than
  merely small. Bit-identity is deliberately not claimed there: the payload is
  decimal text at ten places, and 1e-8 is the strongest true statement.

  Inlined cash flows are capped at a 4 MB budget. On the seven-instrument
  sample nothing is capped and the file is about 59 KB; on the 1248-instrument
  stress portfolio 869 instruments carry flows and the report is 4.9 MB against
  36 MB of `valuations.json`. An instrument past the budget keeps its table row
  and its metrics, and says so in place of its chart. Tables and JSON are never
  truncated.

- `--benchmark` measures and prints repricing throughput. It is **off by
  default**, because it reprices the whole book 120,000 times: on the
  1248-instrument stress portfolio that turned a 1.2-second valuation into
  2m47s, and it says nothing about the output of the run it is attached to.
  The figures in `BENCHMARK.md` come from JMH (`make bench`), not from this
  flag.

- `--static-report` writes `report.html` with no script element at all. It is
  not a cut-down mode: the interactive report is progressive enhancement over
  exactly that document, so every table, every number and every chart is still
  there. What goes is row selection, sorting, filtering and the cash-flow
  drilldown. On the sample portfolio the static file is 32 KB against 56 KB.
  Offering the switch is cheaper than asking anyone to take the
  progressive-enhancement claim on trust, and `valuations.json` is
  byte-identical either way.

---

## Reviewing with your own data

The visualisation has no separate input. It renders whatever the engine was
given, so pointing it at your own instruments is the ordinary run:

```sh
java -jar target/bond-engine-1.0.0.jar \
  --termsheets /path/to/your-termsheets.csv \
  --marketdata /path/to/your-quotes.csv \
  --valuation-date 2026-06-15 \
  --out out
```

Then open `out/report.html` in any browser. There is no server to start, no
port to pick and no network access at any point: the file carries its own
data, so `file://` is enough and the report works on a disconnected machine.

Two CSVs are the minimum. `termsheets.csv` and `marketdata.csv` are documented
in full under **Input format** above, and
[`tests/resources/sample/`](tests/resources/sample/) holds a working example of
every file to copy and edit. The quote file needs one row per instrument, and
the run fails rather than guessing if an instrument has no quote.

Each optional file adds its own section to both the JSON and the report:

| Add this | And the report gains |
|---|---|
| `--coupon-schedule <csv>` | step-up coupons honoured in every cash flow and chart |
| `--amortization <csv>` | principal tranches, visible as a falling outstanding notional and a WAL below time to maturity |
| `--elasticity <csv>` | the placement demand table and revenue curves |
| `--curve <csv>` | curve-discounted prices, the basis and the spread to the curve, shown per instrument in the detail panel |

An unrecognised option is rejected rather than ignored, so a mistyped
`--elasticty` fails with exit code 2 instead of producing a complete and
plausible report with a whole section quietly missing.

A larger book changes nothing about how it is used.
[`tests/resources/stress/`](tests/resources/stress/) is a 1248-instrument
portfolio that exercises the same path:

```sh
java -jar target/bond-engine-1.0.0.jar \
  --termsheets tests/resources/stress/termsheets.csv \
  --marketdata tests/resources/stress/marketdata.csv \
  --coupon-schedule tests/resources/stress/coupon-schedule.csv \
  --amortization tests/resources/stress/amortization.csv \
  --valuation-date 2026-06-15 \
  --out out/stress
```

Three things worth doing once the report is open. Click any row and read the
conventions line under the heading, which is the quickest check that the
engine parsed your term sheet the way you meant it. Sort by DV01 or by spread
to find the instrument you actually care about. And compare the detail panel's
figures against `valuations.json` for the same instrument. Every one of them
is shown at ten decimals, including the risk metrics and the yield, which the
panel prints as the decimal fraction the JSON stores rather than as a percent,
so the two agree digit for digit. The report never reformats a price; it
displays the one the engine computed. The cash-flow table carries its own
check as two footer rows, the present-value column's sum and the dirty price
scaled to face. They are shown to six decimals and agree there. They are not
shown to ten, because the browser re-derives each present value from the
inlined ten-decimal text rather than from the engine's binary doubles, which
costs up to about 5e-8 in the units of the printed amount.

If anything in the browser looks wrong, `valuations.json` is the authority and
`--static-report` removes the browser from the question entirely.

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
