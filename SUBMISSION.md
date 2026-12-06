# Problem 1: High-Precision Bond Pricing Engine

**Candidate Name:** Akashkrishna Choudhary
**Institution & Roll Identifier:** Vellore Institute of Technology Bhopal, 23BCE11110
**GitHub Repository Link:** https://github.com/DreadVoice/high-precision-bond-engine
**Target Commit Hash:** fa674711f543298362e7badee113d2d764c67a94
**NeoPAT ID:** A3M1R5H7

## 1. Problem Definition

Pricing a bond is not hard because of the discounting: conventions
disagree on day counts, price-to-yield has no closed form,
results must be bit-reproducible, and a marketplace reprices thousands per tick.
On 1bn at 8% a mis-counted day is ~219,000; "approximately right" is a defect.

## 2. Solution Approach with use case

1. Supply `termsheets.csv`, `marketdata.csv` and an explicit valuation date.
2. Run `./run.sh`, or `run.ps1` on Windows. Container route in `README.md`.
3. Read `valuations.json`, or open `report.html`: prices, accrued, YTM,
   sensitivities, schedules.
4. Optional: `--elasticity` for revenue analysis, `--curve` for
   term-structure valuation and spread to curve.

## 3. User Interface Design

A CLI, plus a self-contained HTML report that inlines its valuations and
opens from disk with no server. Click a row for conventions, ten-decimal
metrics, a price/yield curve and schedule. Java renders all of it
unconditionally, so script is enhancement and `--static-report` drops it; a
test reruns the browser's sum to 1e-8.

## 4. System Architecture & Technical Approach

Present value of remaining flows, time in **coupon periods** not years:

`P = sum_i c_i / (1 + y/m)^(n_i)`, `n_i` the distance to flow `i` in coupon
periods

Regular periods advance `n_i` by one, so exponents stay integers and par
holds to about ten ulps; an odd period advances it by its measured length in
ICMA notional periods. In year space that exponent is (actual
days)/365, not 0.5, and par fails in the eighth decimal.

Yield inversion: Newton on the analytic derivative, Brent fallback bracketed
by monotonicity of PV in yield.

Throughput: the portfolio flattens into **struct-of-arrays**, so the hot loop
scans two contiguous `double[]`.

## 5. Invariants, Concurrency & Edge Conditions

Tested: par to 1.3e-13 under every convention, asserted at 1e-12;
`dirty == clean + accrued` to 1e-12; price strictly decreasing in yield;
round-trip parity; sensitivities against finite differences; byte-identical
output under a golden hash. All are self-consistency properties, and all held
while odd periods paid a full coupon: an invariant shows only
self-agreement, so each is paired with a published price.

Concurrency splits by instrument, never within a reduction: `--parallel`
prices into indexed slots, so the golden hash is unchanged, 7.8x faster on
1248 instruments and 20x slower on seven. Splitting a bond's own sum would break it,
addition not being associative. A static test fails the build if any source
reads the clock.

1248 generated out-of-sample instruments cover day-of-month 29-31, February
29, every convention, stubs, step-ups and amortization. **300 tests passing.**

## 6. Empirical Benchmarks & Performance Metrics

From `mvn clean`: **6.6-8.0s** warm, **46-69s** cold. Container **39s** warm,
**122-140s** genuinely cold on this 1.1 MB/s link, clearing the mandate above
0.76 MB/s.

JMH (JDK 26, i5-12500H), 100,000 bonds, 2.64M flows, forks
pinned to P-cores: **5.78M valuations/s**, 6.56ns per flow, **8.39x** the
per-bond reference. Unpinned, every figure halves.

## 7. Trade-Off Analysis & Scalability Limits

**Java 21, zero runtime dependencies**: records and sealed types move
invariants into the compiler. `double` over `BigDecimal`, validated to 5e-9
externally. Analytic risk over repricing: one pass, not three.

At 10x scale **memory bandwidth** binds: cost per flow rises 5.51 to 6.56ns
from 333 flows to 2.64M across 42MB. Remediation: cache-resident blocking,
then the Vector API.

## 8. AI Assistance Audit Log

**Tools:** Claude Opus for scaffolding, tests and docs.

**Method.** An AI that has read the engine inherits its errors, so an agent
denied this repository, given only public sources and a schema, wrote its own
pricer: 59 Treasuries agreed to 5e-9, the printing floor, on eight metrics.
Further agents reviewed independently, each attacking a dimension the
survivors held fixed: seven defects, three introduced by the fixes before
them. One falsified two documented claims about the solver's edges; fixing
the units moved the golden hash, 101.75 now repricing to 101.7500000000 and
solve time going flat in notional. Isolation makes
agreement evidence, not echo; review makes a green suite falsifiable.

**Case 1.** A gap neither implementation had: Treasury's auction math
(31 CFR 356 App. B) gives the fractional first period *simple* interest where
the textbook form compounds. Identical on a coupon date, so par hides it;
0.019 per 100 at 8% yield. Pinned to ten published prices.

**Case 2.** Reviewers sourcing real Indian, US and EU instruments found
ACT/ACT ISMA measuring a stub against its own bounds, so odd periods paid a
*full* coupon: 41.25 per 1000 where Rule 251 gives 17.26. The semi-annual
Treasury corpus never exercises a notional period, so it missed this too.
Pinned to Spain's published 1.397260% stub coupon.
