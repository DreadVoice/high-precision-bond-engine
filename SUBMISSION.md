# Problem 1: High-Precision Bond Pricing Engine

**Candidate Name:** Akashkrishna Chouhdary
**NeoPAT ID:** A3M1R5H7
**Institution & Roll Identifier:** Vellore Institute of Technology Bhopal, 23BCE11110
**GitHub Repository Link:** https://github.com/DreadVoice/high-precision-bond-engine
**Target Commit Hash:** [FILL: SHA]

## 1. Problem Definition

Pricing a bond discounts its payments to a settlement date. The difficulty is
elsewhere: conventions disagree on day counts, price-to-yield has no closed form,
results must be bit-reproducible, and a marketplace reprices thousands per tick.
On 1bn at 8% a mis-counted day is ~219,000; "approximately right" is a defect.

## 2. Solution Approach

Term sheets and quotes as CSV plus an explicit valuation date; out come prices,
accrued interest, YTM, sensitivities and cash-flow schedules as JSON. Optional files extend it: elasticity adds revenue analysis,
`demand_model` required since a point elasticity pins a slope not a curve; a
zero curve adds term-structure valuation and the spread from quote to curve.

Trade-offs. **Java 21, zero runtime dependencies**: sealed types and records
move invariants into the compiler. **Tests outside the container build**: the mandate
covers the solution.

## 3. User Interface Design

A CLI, plus a self-contained HTML report that inlines its own valuations and
opens from disk with no server. Click a row for conventions, ten-decimal
metrics, a price/yield curve and its cash-flow schedule. Java renders it all
unconditionally, so the script is enhancement and `--static-report` drops it;
a test reruns the browser's sum over the emitted text to 1e-8.

## 4. System Architecture & Technical Approach

Present value of remaining flows, time in **coupon periods** not years:

`P = Σ cᵢ(1 + y/m)^(−nᵢ)`, `nᵢ = (1 − w) + (i − 1)`

`w` the elapsed fraction of the current period. In year space a coupon-date
settlement discounts by (actual days)/365, not 0.5, so par fails in the eighth
decimal; in period space exponents are integers and par is exact.

Yield inversion: Newton on the analytic derivative, Brent fallback bracketed
by monotonicity of PV in yield, since Newton diverges on long-dated low-coupon
bonds.

Throughput: the portfolio flattens into **struct-of-arrays**, amounts and
exponents in two contiguous `double[]`, so the hot loop is a sequential scan.

## 5. Invariants, Concurrency & Edge Conditions

Tested: par exact to 1e-10 under every convention; `dirty == clean + accrued` to
1e-12; price strictly decreasing in yield; round-trip parity; sensitivities
against finite differences; byte-identical output
against a golden hash.

Concurrency splits by instrument, never within a reduction. `--parallel` prices
bonds into indexed slots, so the golden hash is unchanged: 7.8x
faster on 1248 instruments, 20x slower on seven. Splitting one bond's sum would break
it, since addition is not associative. A static test fails the build if
any source reads the clock.

Edge cases are generated, not hand-picked: 1248 out-of-sample instruments covering day-of-month 29-31, February 29, every convention, stubs, step-ups and amortization, which found a Brent bracket overflowing on 50-year monthly bonds.
**250 tests passing.**

## 6. Empirical Benchmarks & Performance Metrics

From `mvn clean`: **6.6-8.0s** warm, **46-69s** cold; container cold build and
run **77-121s**, against the 3-minute mandate.

JMH (JDK 26, i5-12500H, 512MB heap), 100,000 bonds, 2.64M flows, forks
pinned to P-cores: **5.78M valuations/s**, 6.56ns per flow, **8.39x** the
per-bond reference; yield solve 5.81us. Unpinned, every figure halves.

## 7. Trade-Off Analysis & Scalability Limits

`double` over `BigDecimal`: validated to 5e-9 against external sources. Analytic risk over repricing: one pass, not three.

**Memory bandwidth** binds, mildly: cost per flow rises 5.51ns to 6.56ns from
333 flows to 2.64M across 42MB, 19%. An earlier draft claimed the reverse,
comparing E-core against P-core runs.

## 8. AI Assistance Audit Log

**Tools:** Claude Opus for scaffolding, tests and docs.

**Method.** An AI that has read the engine inherits its errors, so a second
agent, denied this repository and given only public sources and a schema,
wrote its own Python pricer over 59 real Treasuries. All 59 agreed to 5e-9, the printing floor, on all eight metrics.
Isolation makes agreement evidence, not echo.

**Case 1.** An AI test asserted DV01 matches a 1bp reprice to 1e-5; it failed by 2.85e-5. Not the engine: DV01 is
*first-order*, the residual exactly `0.5·C·P·h²`.
Fix: assert that identity to 1e-7.

**Case 2.** A generated test asserted 10,000 per 100 face
must throw as unreachable. It is not: PV decreases strictly in yield, so every
positive price is reachable at some negative yield. Fix: assert one that round-trips.

**Case 3.** An AI-generated JMH module declared its annotation processor
`provided`, which JDK 23 stopped honouring: the build passed, running it
failed. Likewise `run.sh` at mode 644.

**Case 4.** It found a gap neither implementation had: Treasury's auction math
(31 CFR 356 App. B) discounts the fractional first period with *simple* interest
where the textbook form compounds it. Identical on a coupon date, so par hides
it; 0.0086 per 100 on a 30-year. Now implemented and pinned to ten published
prices.
