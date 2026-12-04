# Problem 1: High-Precision Bond Pricing Engine

**Candidate Name:** Akashkrishna Chouhdary
**NeoPAT ID:** A3M1R5H7
**Institution & Roll Identifier:** Vellore Institute of Technology Bhopal, 23BCE11110
**GitHub Repository Link:** https://github.com/DreadVoice/high-precision-bond-engine
**Target Commit Hash:** [FILL: SHA]

## 1. Problem Definition

Pricing a bond discounts its payments to a settlement date. The difficulty is
elsewhere: conventions disagree on day counts, price-to-yield has no closed form, results
must be bit-reproducible for audit, and a marketplace reprices thousands per
tick. On 1bn at 8%, one mis-counted day is ~219,000 of interest; "approximately right" is a defect.

## 2. Solution Approach

Supply term sheets and quotes as CSV plus an explicit valuation date; receive
prices, accrued interest, YTM, risk sensitivities and cash-flow schedules as JSON
and an HTML report. An elasticity file adds revenue analysis.
`demand_model` is required: a point elasticity pins a point and a slope, not a
curve, and the constant-elasticity reading has no interior revenue optimum,
reported as `null` not a search bound.

Trade-offs. **Java 21, zero runtime dependencies**: reproducibility and
cold-build speed over convenience; sealed types and records move invariants into
the compiler. **Tests outside the container build**: the mandate
covers running the solution, not the suite; CI runs it.

## 3. User Interface Design

A CLI, plus a static HTML report (inline SVG, no JS) plotting
price/yield with the quoted point marked, so two invariants are visible: the
curve slopes down, and bends.

## 4. System Architecture & Technical Approach

Present value of remaining flows, time in **coupon periods** not years:

`P = Σ cᵢ(1 + y/m)^(−nᵢ)`, `nᵢ = (1 − w) + (i − 1)`

`w` the elapsed fraction of the current period under its day count.
Load-bearing: in year space a semi-annual bond settling on a
coupon date discounts by (actual days)/365, not 0.5, so par fails in the
eighth decimal; in period space exponents are exactly 1, 2, 3, and par holds
exactly.

Yield inversion: Newton on the analytic derivative (3-4 iterations), with a Brent
fallback bracketed by strict monotonicity of PV in yield, since Newton diverges on long-dated low-coupon bonds. `DayCount` is a
sealed interface, so the compiler proves every dispatch exhaustive.

Throughput path: the portfolio flattens into **struct-of-arrays**, amounts and
exponents in two contiguous `double[]` with an offset index, so the hot loop is a
sequential scan the JIT unrolls.

## 5. Invariants, Concurrency & Edge Conditions

Tested: par exact to 1e-10 under every convention; `dirty == clean + accrued` to
1e-12; price strictly decreasing in yield; round-trip parity to 1e-10 over 400
instruments; sensitivities matching
finite differences; batch matching the reference to 1e-12; discount factors
strictly decreasing, so forwards stay positive; byte-identical output against a
golden hash.

Float reductions stay single-threaded: addition is not associative, so parallel
summation breaks bit-reproducibility. The valuation date is always
explicit, and a static test fails the build if any source reads the clock.

Edge cases: zero-coupon and negative yields; settlement a day before maturity;
front and back stubs; end-of-month rolls through February; 30/360 US end-of-February divergence; step-up coupons; amortizing principal, where par generalises to the outstanding balance.
**172 tests passing.**

## 6. Empirical Benchmarks & Performance Metrics

From `mvn clean`: **6.6-8.0s** warm, **46-69s** on an empty Maven cache;
container cold build and run **77-121s**, against the 3-minute mandate.

JMH (JDK 26, 16 cores, 512MB heap): 100,000 bonds of 2.64M flows
at **6.05M valuations/s**, 6.26ns per discounted flow, **9.69x** the
per-bond reference. Yield inversion 5.9us on a 49-flow bond. Small portfolios are
noise-dominated (`BENCHMARK.md`).

## 7. Trade-Off Analysis & Scalability Limits

`double` over `BigDecimal`: exact rounding at the presentation boundary,
preserving the vectorised path. Analytic risk over repricing: one pass, not three.

I expected **memory bandwidth** to bind; it did not. Across
42MB of arrays, cost per flow *improved*, 9.25ns to 6.26ns: the wall is above
this scale. Remediations: cache-resident blocking, the Vector API, then
parallelising *across* bonds with ordered accumulations. Schedule generation,
O(periods) per bond, dominates that solve; caching removes it.

## 8. AI Assistance Audit Log

**Tools:** Claude Opus for scaffolding, tests and docs; domain
mathematics hand-specified and independently verified.

**Case 1.** An AI-authored test asserted DV01 matches a 1bp reprice to
1e-5; it failed by 2.85e-5. The test was wrong, not the engine: DV01 is
*first-order*, the residual exactly the convexity term `0.5·C·P·h²`.
Fix: assert `P − P(y+h) = DV01 − 0.5·C·P·h²` to 1e-7.

**Case 2.** A generated test asserted 10,000 per 100 face is unreachable and
must throw. It is not: PV decreases strictly in yield, so every positive price is
reachable at some negative yield. Fix: assert a negative yield that round-trips,
plus a target beyond the solver's domain floor.

**Case 3.** The AI-generated JMH module declared its annotation processor in
`provided` scope, which JDK 23 stopped honouring: the build passed; only
running it revealed `BenchmarkList` missing. Likewise `run.sh` at mode 644, exit 126 in CI.
