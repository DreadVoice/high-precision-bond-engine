# Problem 1: High-Precision Bond Pricing Engine

**Candidate Name:** [FILL]
**Institution & Roll Identifier:** [FILL: VIT | Roll Number]
**GitHub Repository Link:** [FILL]
**Target Commit Hash:** [FILL: SHA at or before Sunday 17:00 IST]

## 1. Problem Definition

Pricing a bond discounts its future payments to a settlement date. The
difficulty is not the discounting: schedules derive from conventions
that disagree about counting days, price-to-yield has no closed form, results
must be bit-reproducible for audit, and a marketplace reprices thousands of
instruments per tick. On 1bn at 8%, one mis-counted day is ~219,000 of interest, so "approximately right" is a defect.

## 2. Solution Approach

Supply term sheets and quotes as CSV plus an explicit valuation date; receive
prices, accrued interest, YTM, risk sensitivities and cash-flow schedules as JSON
and an HTML report. One command runs it.

Trade-offs. **Java 21, zero runtime dependencies**: reproducibility and
cold-build speed over library convenience; sealed types and records move
invariants into the compiler. **Tests outside the container build**: the mandate
covers running the solution, not the suite, which runs in CI.

## 3. User Interface Design

A CLI, plus a static HTML report (inline SVG, no JS or server) plotting
price/yield with the quoted point marked. The chart makes two invariants visible:
the curve slopes down, and it bends.

## 4. System Architecture & Technical Approach

Present value of remaining flows, time in **coupon periods** not years:

`P = Σ cᵢ(1 + y/m)^(−nᵢ)`, `nᵢ = (1 − w) + (i − 1)`

`w` being the elapsed fraction of the current period under the instrument's own
day count. This is load-bearing: in year space a semi-annual bond settling on a
coupon date discounts by (actual days)/365, not exactly 0.5, so par pricing fails
in the eighth decimal. In period space exponents are exactly 1, 2, 3, … and par
holds to the last bit.

Yield inversion: Newton on the analytic derivative (3 to 4 iterations), with a
guaranteed Brent fallback bracketed by strict monotonicity of PV in yield,
because Newton alone diverges on long-dated low-coupon bonds far from par. `DayCount` is
a sealed interface over records, so the compiler proves every dispatch
exhaustive.

Throughput path: the portfolio flattens into **struct-of-arrays**, with amounts and
exponents in two contiguous `double[]` with an offset index, so the hot loop is a
sequential scan the JIT unrolls and the prefetcher predicts, with no pointer
chasing or allocation.

## 5. Invariants, Concurrency & Edge Conditions

Tested: par exact to 1e-10 under every convention; `dirty == clean + accrued` to
1e-12; price strictly decreasing in yield; round-trip parity to 1e-10 over 400
randomised instruments; positive convexity; analytic sensitivities matching
finite differences; batch matching the reference to 1e-12; discount factors
strictly decreasing, so forwards stay positive; byte-identical output against a
golden hash.

Float reductions are single-threaded: addition is not associative, so parallel
summation would break bit-reproducibility. The valuation date is always
explicit, and a static test fails the build if any source file reads the clock.

Edge cases: zero-coupon and negative yields; settlement one day before maturity;
front and back stubs; end-of-month rolls through February, leap and non-leap; 30/360 US end-of-February divergence; malformed inputs; step-up coupons; amortizing principal, where par generalises to the outstanding balance.
**158 tests passing.**

## 6. Empirical Benchmarks & Performance Metrics

End-to-end build and run: **3.8s** against the 3-minute mandate.

[FILL from `make bench`: JMH throughput vs per-bond reference; solve latency; CPU,
JDK, heap.]

## 7. Trade-Off Analysis & Scalability Limits

`double` over `BigDecimal`: exact rounding at the presentation boundary,
preserving the vectorised path. Analytic risk over repricing: one pass, not three.

At 10x scale the bottleneck moves from arithmetic to **memory bandwidth**, the
scan becoming bound by streaming cash-flow arrays through cache. Remediation,
ordered: partition into cache-resident blocks; widen the loop with the Vector API;
then parallelise *across* bonds, keeping each bond's accumulation ordered so
determinism survives. Schedule generation is also O(periods) per bond per
settlement; caching removes it.

## 8. AI Assistance Audit Log

**Tools:** Claude Opus (Claude Code) for scaffolding, tests and docs. Domain
mathematics was hand-specified and verified against hand-computed values.

**Case 1.** The AI-authored test `dv01PredictsOneBasisPointMove` asserted DV01
matches an actual 1bp reprice to 1e-5. It failed by 2.85e-5. The assumption was
wrong, not the engine: DV01 is *first-order*, and the residual is precisely the
convexity term `0.5·C·P·h²` = 2.66e-5 here. Fix: assert the second-order expansion
`P − P(y+h) = DV01 − 0.5·C·P·h²` to 1e-7, pinning DV01 and convexity
*simultaneously* against a real reprice.

**Case 2.** A generated test asserted a price of 10,000 per 100 face is
unreachable and must throw. It did not, correctly: PV decreases strictly in
yield, so every positive price is reachable at some negative yield. Fix: assert
it solves to a negative yield and round-trips, plus a separate test for targets
beyond the solver's domain floor.
