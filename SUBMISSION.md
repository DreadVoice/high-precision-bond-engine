# Problem 1: High-Precision Bond Pricing Engine

**Candidate Name:** [FILL]
**Institution & Roll Identifier:** [FILL: VIT | Roll Number]
**GitHub Repository Link:** [FILL]
**Target Commit Hash:** [FILL: SHA at or before Sunday 17:00 IST]

## 1. Problem Definition

Pricing a bond discounts its future payments to a settlement date. The
difficulty is elsewhere: conventions disagree about counting days, price-to-yield has no closed form, results
must be bit-reproducible for audit, and a marketplace reprices thousands of
instruments per tick. On 1bn at 8%, one mis-counted day is ~219,000 of interest, so "approximately right" is a defect.

## 2. Solution Approach

Supply term sheets and quotes as CSV plus an explicit valuation date; receive
prices, accrued interest, YTM, risk sensitivities and cash-flow schedules as JSON
and an HTML report. One command runs it.

Trade-offs. **Java 21, zero runtime dependencies**: reproducibility and
cold-build speed over library convenience; sealed types and records move
invariants into the compiler. **Tests outside the container build**: the mandate
covers running the solution, not the suite; it runs in CI.

## 3. User Interface Design

A CLI, plus a static HTML report (inline SVG, no JS or server) plotting
price/yield with the quoted point marked, making two invariants visible: the
curve slopes down, and it bends.

## 4. System Architecture & Technical Approach

Present value of remaining flows, time in **coupon periods** not years:

`P = Σ cᵢ(1 + y/m)^(−nᵢ)`, `nᵢ = (1 − w) + (i − 1)`

`w` being the elapsed fraction of the current period under its own day count. This is load-bearing: in year space a semi-annual bond settling on a
coupon date discounts by (actual days)/365, not exactly 0.5, so par pricing fails
in the eighth decimal. In period space exponents are exactly 1, 2, 3, and par
holds to the last bit.

Yield inversion: Newton on the analytic derivative (3-4 iterations), with a
guaranteed Brent fallback bracketed by strict monotonicity of PV in yield,
because Newton alone diverges on long-dated low-coupon bonds far from par. `DayCount` is
a sealed interface over records, so the compiler proves every dispatch
exhaustive.

Throughput path: the portfolio flattens into **struct-of-arrays**, amounts and
exponents in two contiguous `double[]` plus an offset index, so the hot loop is a
sequential scan the JIT unrolls, with no pointer chasing.

## 5. Invariants, Concurrency & Edge Conditions

Tested: par exact to 1e-10 under every convention; `dirty == clean + accrued` to
1e-12; price strictly decreasing in yield; round-trip parity to 1e-10 over 400
randomised instruments; positive convexity; analytic sensitivities matching
finite differences; batch matching the reference to 1e-12; discount factors
strictly decreasing, so forwards stay positive; byte-identical output against a
golden hash.

Float reductions stay single-threaded: addition is not associative, so parallel
summation breaks bit-reproducibility. The valuation date is always
explicit, and a static test fails the build if any source file reads the clock.

Edge cases: zero-coupon and negative yields; settlement one day before maturity;
front and back stubs; end-of-month rolls through February, leap and non-leap; 30/360 US end-of-February divergence; malformed inputs; step-up coupons; amortizing principal, where par generalises to the outstanding balance.
**158 tests passing.**

## 6. Empirical Benchmarks & Performance Metrics

End-to-end build and run: **3.8s** against the 3-minute mandate.

JMH (JDK 26, 16 cores, 512MB heap, 2 forks): 100,000 bonds of 2.64M cash flows
at **6.05M bond valuations/s**, 6.26ns per discounted flow, **9.69x** the
per-bond reference. Yield inversion 5.9us on a 49-flow 24-year bond. Smaller
portfolios are noise-dominated (±62%); see `BENCHMARK.md`.

## 7. Trade-Off Analysis & Scalability Limits

`double` over `BigDecimal`: exact rounding at the presentation boundary,
preserving the vectorised path. Analytic risk over repricing: one pass, not three.

I expected **memory bandwidth** to bind; it did not. Across
42MB of arrays, cost per flow *improved*, 9.25ns to 6.26ns, so the wall sits
above this scale. Remediations, ordered: cache-resident blocking; the Vector
API; then parallelising *across* bonds, accumulations left ordered so
determinism survives. Schedule generation, O(periods) per bond per settlement,
dominates that 5.9us solve; caching removes it.

## 8. AI Assistance Audit Log

**Tools:** Claude Opus (Claude Code) for scaffolding, tests and docs. Domain
mathematics was hand-specified and verified against hand-computed values.

**Case 1.** The AI-authored test `dv01PredictsOneBasisPointMove` asserted DV01
matches an actual 1bp reprice to 1e-5. It failed by 2.85e-5. The assumption was
wrong, not the engine: DV01 is *first-order*, the residual being exactly the
convexity term `0.5·C·P·h²` = 2.66e-5. Fix: assert the second-order expansion
`P − P(y+h) = DV01 − 0.5·C·P·h²` to 1e-7, pinning both
against a real reprice.

**Case 2.** A generated test asserted 10,000 per 100 face is
unreachable and must throw. It did not, correctly: PV decreases strictly in
yield, so every positive price is reachable at some negative yield. Fix: assert
it solves to a negative yield and round-trips, plus one for targets beyond
the solver's domain floor.
