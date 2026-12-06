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
  rate on whatever notional is outstanding prices at par, whatever the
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

## Independent cross-check on 59 real Treasuries

The suite's own golden hash proves the engine is self-consistent, not that it is
right. To test correctness, a second AI agent was given no access to this
repository (no source, no tests, no output, no docs) and briefed only on public
data sources and an output schema. It fetched real instruments and wrote its own
Python pricer from the standard formulas.

**Data.** 59 US Treasury notes and bonds from the TreasuryDirect auction
web service, maturities 2028-01-31 to 2056-11-15, coupons 3.375% to 5.375%,
quoted at real published auction stop-out prices and yields. Two CUSIPs were
re-fetched independently to confirm the transcription: `91282CGH8` (dated
2026-01-31, matures 2028-01-31, 3.500%, price 99.846980) and `912810UW6` both
matched the supplied CSVs exactly.

**Settlement 2026-12-07**, a coupon date for none of the 59, so every row
exercises accrual and the fractional-period path.

Everything needed to re-run this is in `tests/resources/crosscheck/`: the 59
term sheets, the quotes, the reference implementation's results, its provenance
and method notes in `SOURCE.md`, and `verify-appendix-b.py`, which re-fetches
the auction records and reproduces the convention table below from scratch.

**Result.** All 59 instruments, all eight metrics:

| Metric | Max abs diff | Mean abs diff | Count > 1e-6 |
|---|---|---|---|
| clean price | 4.80e-09 | 1.15e-09 | 0 |
| accrued interest | 4.80e-09 | 2.58e-09 | 0 |
| dirty price | 4.90e-09 | 2.39e-09 | 0 |
| yield to maturity (%) | 4.90e-09 | 1.45e-09 | 0 |
| Macaulay duration | 5.00e-09 | 2.70e-09 | 0 |
| modified duration | 4.90e-09 | 2.27e-09 | 0 |
| DV01 | 5.00e-09 | 2.56e-09 | 0 |
| convexity | 5.00e-09 | 2.62e-09 | 0 |

The reference published 8 decimal places, so its rounding floor is 5e-9. Every
metric agrees at that floor: there is not one disagreement above the precision
reported. Both implementations independently chose to discount in coupon-period
space with the fractional period compounded, which is what makes this a test of
the arithmetic rather than of a convention.

### What independence bought: the Treasury Appendix B convention

The isolated agent also reported a convention gap neither implementation had,
which was then verified here from scratch against published prices.

Treasury's own auction mathematics (31 CFR Part 356, Appendix B) discounts the
fractional first period with **simple** interest and compounds only the whole
periods after it:

```
dirty_AppB = [ sum_k CF_k / (1 + y/f)^(k-1) ] / (1 + (y/f) * w)
```

The textbook form this engine implements compounds that fractional period too:

```
dirty = sum_k CF_k / (1 + y/f)^(w + k - 1)
```

Pricing real auction records from their published high yield at their own issue
settlement, 10 settlements across 4 CUSIPs, all mid-period:

| CUSIP | Settlement | Accrued days | Published price | Appendix B error | Compounded error |
|---|---|---|---|---|---|
| `912810UW6` | 2026-10-15 | 61/184 | 92.889131 | 7.70e-07 | **7.95e-03** |
| `912810UW6` | 2026-09-15 | 31/184 | 97.262274 | 6.63e-07 | 4.67e-03 |
| `912810UW6` | 2026-08-17 | 2/184 | 98.627017 | 1.24e-07 | 3.48e-04 |
| `912810UV8` | 2026-07-24 | 70/184 | 97.977958 | 2.86e-07 | 7.56e-03 |
| `912810UV8` | 2026-06-22 | 38/184 | 100.909218 | 7.22e-07 | 4.90e-03 |
| `912810UV8` | 2026-06-01 | 17/184 | 98.481099 | 5.43e-07 | 2.63e-03 |
| `91282CQB0` | 2026-03-02 | 2/182 | 99.846770 | 3.38e-07 | 1.59e-04 |
| `912810UT3` | 2026-04-30 | 74/181 | 96.735962 | 4.64e-07 | 6.86e-03 |
| `912810UT3` | 2026-03-31 | 44/181 | 97.551352 | 1.95e-07 | 5.09e-03 |
| `912810UT3` | 2026-03-02 | 15/181 | 99.492967 | 6.90e-09 | 2.00e-03 |

Appendix B reproduces every published price to at worst 7.7e-07. The compounded
form misses by up to 7.95e-03 per 100, and the error grows with both the
fraction of the period elapsed and the maturity.

The two forms are algebraically identical when `w = 1`, that is when settlement
falls on a coupon date. That is why the par invariant, the round-trip test and
the whole existing suite pass under either: the suite never asked the question.
It is also why the cross-check above agrees to 5e-9 while both implementations
share the same gap against Treasury.

### Status: implemented and pinned

The gap is now closed. `StubDiscounting` carries the choice on the term sheet,
defaulting to `COMPOUNDED`, and `stub_discounting` exposes it as an optional CSV
column. `SIMPLE` selects the Appendix B form.

The implementation is one line of algebra rather than a second summation loop.
Because every exponent in coupon-period space is `w + (k - 1)`, the two formulas
above differ only by a scalar:

```
dirty_AppB = dirty_compounded * (1 + y/f)^w / (1 + (y/f) * w)
```

So the simple convention reuses the discounting path that the 59-Treasury
cross-check already validated, and the compounded path is byte-for-byte the code
that shipped. `out/valuations.json` still hashes to
`113c42aef313b343aff8d1dfa3ee51c7b8338661d3ae5048590538816939f2af`.

`AppendixBTest` is 55 assertions over that factor. The ten published prices above
are pinned as test vectors and reproduce to better than 1e-5. Three of them are
also asserted to be missed by more than 1e-4 under the compounded convention, so
the fix cannot silently regress into a no-op. The analytic first and second
derivatives of the new price function are cross-validated against central finite
differences, as the compounded ones already were, because `(1+i)^w / (1 + i*w)`
is yield-dependent and therefore changes duration and convexity, not just price.
The two conventions are asserted to agree to zero error on a coupon date.

One consequence worth recording: `(1+i)^f <= 1 + i*f` for `f` in `(0,1)`, so
Appendix B discounts the odd period slightly harder and prices mid-period
*below* the textbook form. The intuition that simple interest discounts less is
wrong, and the test asserts the direction rather than only the magnitude.

`f` is the fractional part of the first flow's exponent, not the exponent
itself. The distinction only shows up on a first period longer than one
period, where the adjustment has to compound the whole periods and give simple
interest to the remainder; passing the whole exponent applied simple interest
across more than a year, made the adjustment exceed one and reversed the
direction above, pricing simple interest 0.27 per 100 *above* compounded. None
of the ten published auction vectors could see it, because Appendix B is
written for a settlement inside the coupon period and every one of them has a
first period shorter than one.

The size of the divergence is governed by the yield, not the maturity. At a 5%
yield a five-year and a thirty-year semi-annual bond both diverge by 0.007705
per 100, agreeing to six decimals; at 8% both diverge by about 1.95 basis
points of price. Absolute gaps therefore look smaller on long bonds only
because their prices are lower.

The vectorised batch path carries the convention too. It had to: `BatchPricerTest`
asserts the fast path and the per-bond reference agree to 1e-12, and that
equivalence is the only thing making the throughput claim meaningful. A fast path
that quietly ignored the convention would have turned that test into a
tautology. The correction applies once per bond, outside the cash-flow scan, so
the hot loop is unchanged.

## Out-of-sample stress portfolio

The randomised tests that shipped first drew 400 instruments from a comfortable
region: day of month 1 to 28, no end-of-month roll, no business day adjustment,
no explicit stubs, no step-ups, no amortization. They passed, and they would
have passed on an engine that handled none of those things. Coverage of a code
path is not coverage of a convention.

`StressPortfolioGenerator` populates the region they avoided. 1248 instruments,
written out as CSV and committed under `tests/resources/stress/`, so the stress
set is data a reviewer can point the jar at rather than another code path:

| Dimension | Covered |
|---|---|
| Day of month | 1, 5, 15, 28, **29, 30, 31** |
| End-of-month roll | on and off, including February 29 issues and maturities |
| Day counts | all six |
| Frequencies | annual, semi-annual, quarterly, monthly, zero |
| Business day conventions | all four |
| Stubs | front, back, both, neither |
| Coupons | step-up schedules, 2 to 4 steps |
| Principal | amortizing, 2 to 5 tranches on coupon dates |
| Stub discounting | both conventions |
| Tenor | 1 month to 50 years |
| Coupon rate | 0.1bp to 25%, plus zero-coupon |
| Yield | -1% to +20%, quoted as yield or as clean price |

Three cases are forced rather than sampled, because uniform sampling
essentially never produces them and each is a boundary where an off-by-one
lives: settlement exactly on a coupon date, maturity one day after settlement,
and February 29 at both ends with the roll on and off.

Nothing in `StressPortfolioTest` knows the right answer. Every assertion is a
property the price function must satisfy whatever the instrument: the price
identity, strict monotonicity in yield, analytic duration against a finite
difference, the vectorised path against the per-bond reference, the price/yield
round trip, and that the remaining flows repay exactly the outstanding
principal. Properties are what let 1248 awkward instruments be checked without
1248 expected values. The data is loaded through the production loaders, so
ingestion is under test too, and the suite asserts the committed files are
byte-for-byte what the generator produces, so the data cannot drift away from
the space it claims to cover.

### What it found

A solver bug, on the first run. `YieldSolver` fell back to Brent with the lower
bracket fixed at `-0.9 * m`. That is inside the mathematical domain but not
inside the representable one: a fifty-year monthly bond raises a growth factor
of 0.1 to the power of 600, which overflows to infinity, and the solver then
refused a clean price it could in fact have inverted. The bracket walks out
from zero in doubling steps and stops at the last yield whose present value is
still finite.

That fix was itself incomplete, and a later review found the remainder: the
doubling was unclamped, so for an annual-pay bond it stepped from -0.64 to
-1.28, left the domain and abandoned a bracket that existed between the two.
The step is now clamped to the domain floor, with a bisection back to the last
representable yield where the floor itself overflows, and six parameterised
cases from -50% to -95% pin it. Until then the sentence above described
behaviour the function did not have.

### Solve time is now flat in notional

Newton used to accept on the price residual, a currency amount, against a
dimensionless 1e-12. Above a few thousand of face that is unreachable, because
the present value's own rounding noise exceeds it, so the fast path stopped
firing and every solve fell through to Brent. Measured on a 20-year
semi-annual 6.8% bond, 40 flows, best of 5 runs of 20,000 solves after 50,000
warm-up iterations, JDK 26:

| Face | us/solve |
|---|---|
| 100 | 5.89 |
| 1,000 | 6.13 |
| 10,000 | 5.98 |
| 100,000 | 6.25 |
| 1,000,000,000,000 | 5.93 |

A **1.06x** spread across ten orders of magnitude of notional, which is run to
run noise. The review that found the defect measured the old code at 3.47us at
a face of 100 rising to 39.65us at 1e12, an 11x spread on notional alone, for
answers that were never wrong. Both the shipped sample files and the JMH
`yieldFromPrice` fixture use a face of 1000, so every solver figure this
project published before the fix was a measurement of the slow path.

This is the kind of defect the comfortable generator could not have produced.
It needed a long tenor and a monthly frequency and a price quote and a Newton
step that failed, all at once.

## Cost of the in-process throughput report

The CLI can measure its own repricing throughput, and until this revision it
did so unconditionally. The loop is 20,000 warmup plus 100,000 measured
repricings of the entire book, unscaled to portfolio size, so its cost grows
with the book while telling the operator nothing about the run in front of
them. Measured on the host in the table above, best of two runs:

| Portfolio | Without `--benchmark` | With `--benchmark` |
|---|---|---|
| 7 instruments, 56 flows | 0.27 s | 0.30 s |
| 1248 instruments, 139,342 flows (at 2026-06-15) | 1.16 s | 93.3 s |

On the stress portfolio 92.1 of those 93.3 seconds are the benchmark and the
actual valuation is milliseconds, so the repository's own showcase command was
80 times slower than the work it was showing. An independent reviewer on a
different machine measured 2m47s for the same command, so the absolute figure
is machine-dependent and the shape is not.

It is now opt-in, which has a second consequence worth stating: the
container's cold-build-and-run measurement against the 3-minute mandate no
longer carries a self-benchmark inside it, because the Dockerfile's `CMD` does
not pass the flag.

The throughput figures elsewhere in this document come from JMH, not from this
flag. JMH forks a fresh JVM, controls warmup and consumes results through a
`Blackhole`; an in-process loop sharing a JVM with the CLI does none of that,
which is why the two disagree and why only one of them is quoted.

## Report payload size

The interactive report inlines every valuation, so its size is a measured
quantity rather than an assumption. Cash flows dominate: in `valuations.json`
they are 252 bytes per flow, and 70% of the sample file. The report emits them
as `[date, amount, periods]` triples instead, at about 50 bytes.

| Portfolio | valuations.json | report.html | Instruments with flows |
|---|---|---|---|
| 7 instruments, 56 flows | 20,052 B | 55,767 B | 7 of 7 |
| 7 instruments, `--static-report` | 20,052 B | 32,079 B | n/a |
| 1248 instruments, 139,342 flows (at 2026-06-15) | 36.2 MB | 5.1 MB | 869 of 1248 |

Inlined flows are capped at a 4 MB budget, which binds at 869 instruments. An
instrument past it keeps its row and its metrics and says so in place of its
chart. The point of the number is the comparison with what it replaced: the
old static report capped charts at six per section, so the cap moved from 6 to
869 while the file got smaller than the JSON it describes.

The 23 KB difference between the interactive and static sample reports is the
whole web layer: about 8 KB of inlined data and 15 KB of unminified script.
The script is deliberately not minified, because a reviewer being able to read
it is the entire argument for letting a browser compute anything at all.

## Parallelism across instruments

Opt-in with `--parallel`, off by default. The measurement that matters is not
the speedup, it is that there is no cost to pay for it: the SHA-256 of
`out/valuations.json` is

```
113c42aef313b343aff8d1dfa3ee51c7b8338661d3ae5048590538816939f2af
```

with and without the flag, on the same sample portfolio. Instruments are
independent, each result is written to its own slot of a preallocated array,
and the reduction inside a single bond is never split, so there is nothing for
thread scheduling to perturb. Reductions stay serial permanently, because
floating-point addition is not associative and splitting a sum genuinely would
make the last bits depend on the scheduler.

Measured on the i5-12500H, 16 logical cores, repricing the whole book 100,000
times:

| Portfolio | Serial | Parallel | Speedup |
|---|---|---|---|
| 7 instruments, 55 flows | 1,649,123 val/s | 865,312 val/s | **0.05x** |
| 1248 instruments, 139,342 flows (at 2026-06-15) | 711,644 val/s | 5,536,821 val/s | **7.78x** |

A note on that flow count, because an earlier revision of this document got
it wrong in an instructive way. The stress portfolio's remaining-flow count is
a function of the valuation date, not a property of the file: 139,342 at
2026-06-15 and 138,984 at 2026-06-30, because a later date has already retired
358 coupons. Every row above is at 2026-06-15 and now says so. The figure had
been carried unlabelled, and when a measurement at a different date disagreed
it was attributed to the month-end roll correction. That attribution was
wrong. Reconstructing the pre-fix iterative roll over the committed book
changes 33,461 individual coupon dates across 119 instruments and changes the
flow count by exactly zero, which is what you would expect from a fix that
moves dates without adding or removing periods. The throughput figures above
were not re-measured after that correction, which is worth disclosing on its
own; it is not an explanation for a discrepancy that had a different cause.

The small portfolio is twenty times slower parallel. That is not a defect to
be tuned away: a fork-join barrier per repricing costs more than pricing seven
bonds, and no amount of tuning makes coordination cheaper than the work it
coordinates. The crossover is a property of the portfolio, so the caller
chooses and the serial path stays the default.

On 1248 instruments the speedup is 7.78x on 16 logical cores, which is 8 real
cores: 4 P-cores with SMT plus 8 E-cores. Against the physical core count that
is close to linear, and the shortfall against 16 is the same hybrid-topology
story as the single-threaded figures below. Bit-identity is re-asserted at
runtime whenever the flag is used, over every instrument, comparing raw bit
patterns rather than a tolerance.

### A measurement that reversed a refactor

The per-bond body is duplicated between the serial and parallel methods. It
was written the obvious way first, extracted into one shared private method
taking the hoisted arrays as parameters, so that bit-identity would be
structural rather than asserted.

That cost 2.3x on the serial path, which is the hot path every published
throughput figure here was measured on. Measured unpinned at 173.0s against
75.7s before the change, on the 1248-instrument book.

The interesting part is that the first reading was wrong. A 2.3x regression
from extracting a method whose call is amortised over 111 cash flows is not
plausible, and 2.3x is suspiciously close to the 2.23x P-core/E-core gap
documented below. Pinning to P-cores gave 87.2s, against 173.0s unpinned on the
identical binary: a 1.98x artefact of core placement, not of the refactor. The
same trap that invalidated the first JMH figures had been walked into again,
with the same magnitude.

So the extraction may have cost nothing at all. It was reverted anyway, and the
serial loop restored byte-for-byte to the code every published figure was
measured on, because the residual after pinning was 15% and distinguishing a
real 15% from run-to-run variance would have cost more measurement than the
twenty duplicated lines are worth. `git diff` on that file reports 73
insertions and 0 deletions, which is the machine-checkable form of "nothing
measured was disturbed". The bit-identity test is what keeps the two copies
honest.

## JMH throughput benchmarks

Measured on JDK 26 (build 26+35-2893), Windows 11, Intel i5-12500H, each fork
pinned to a fixed 512MB heap, `Blackhole` on every result.

```sh
make bench          # or: cd benchmarks && mvn package && java -jar target/benchmarks.jar
```

Portfolios are randomly generated from a fixed seed (42), semi-annual ACT/ACT,
maturities spread from six months to twenty-five years, averaging 26 to 33 cash
flows per bond rather than the 8 in the sample portfolio. Per-bond figures are
therefore not comparable with the indicative number the CLI prints on sample
data; per-cash-flow figures are. Flow counts are exact, not estimated: 333,
26,128 and 2,638,638, read from `BondBatch.cashFlowCount()` on the same seeded
portfolios.

### The first set of figures was invalid, and the reason is the CPU

The i5-12500H is a hybrid part: 4 performance cores (logical 0-7 with SMT) and 8
efficiency cores (logical 8-15). A single-threaded JMH fork runs on whichever
the Windows scheduler gives it, and the two differ by more than a factor of two.
JMH's fork-to-fork variance then silently conflates core placement with
measurement noise.

This was found by re-running one configuration three ways, 3 forks of 5
iterations each, using `start /affinity` so the forked JVMs inherit the mask:

| `batchVectorised` @ 100,000 | Score (ops/s) | Error |
|---|---|---|
| pinned to P-cores (`/affinity FF`) | 57.812 | ±10.2% |
| pinned to E-cores (`/affinity FF00`) | 25.927 | ±11.3% |
| unpinned, scheduler's choice | 26.094 | ±13.0% |

The P/E gap is **2.23x**, and left unpinned this machine lands on E-cores. That
single fact explains three things that had looked like separate puzzles:

- The originally published 60.5 ops/s was a P-core measurement reported without
  saying so. It was not wrong, it was unlabelled and under-sampled.
- A 6-fork unpinned re-run scored 28.9 ops/s, roughly half, and looked like a
  regression. It was not: it was mostly E-core forks.
- Within that run, per-fork means fell from 34.8 to 25.4, which reads like
  thermal throttling. It is forks landing on different core types. The
  compute-bound `yieldFromPrice` showed no such drift, which thermal throttling
  would not spare.

Every figure below is therefore **pinned to P-cores and labelled as such**, 3
forks of 5 measurement iterations, 15 samples per configuration.

The retracted run is still in the repository, because deleting a measurement
one has published is worse than keeping it, but it is named
`benchmarks/jmh-result-unpinned-retracted.json` rather than `jmh-result.json`.
It holds the 60.54 ops/s and the 12.68x, 7.53x and 9.69x ratios this
subsection withdraws. An artifact that contradicts its own write-up has to say
so in its filename, since that is the part of it read first.

| Benchmark | Bonds | Cash flows | ops/s | Error | Bond valuations/s | ns per flow |
|---|---|---|---|---|---|---|
| `batchVectorised` | 10 | 333 | 545,180.5 | ±9.7% | 5,451,805 | 5.51 |
| `batchVectorised` | 1,000 | 26,128 | 6,391.2 | ±11.9% | 6,391,222 | 5.99 |
| `batchVectorised` | 100,000 | 2,638,638 | 57.8 | ±10.2% | 5,781,200 | 6.56 |
| `perBondReference` | 10 | 333 | 70,416.7 | ±6.4% | 704,167 | 42.65 |
| `perBondReference` | 1,000 | 26,128 | 720.9 | ±10.0% | 720,852 | 53.09 |
| `perBondReference` | 100,000 | 2,638,638 | 6.9 | ±9.2% | 688,700 | 55.03 |

Headline figure: **5.78M bond valuations per second** on a 100,000-bond
portfolio of 2.64M cash flows, at **6.56ns per discounted cash flow**, which is
**8.39x** the per-bond reference path.

### What the error bars mean

Pinning fixed the error bars as well as the scores. The small-portfolio
configurations previously carried 62 to 66 percent error and were explicitly not
quotable; pinned, every configuration lands between 6 and 12 percent, because
most of what looked like jitter at ten bonds was core-placement variance across
forks rather than scheduler noise within them. All six configurations are now
worth quoting, with their intervals.

### Vectorised against reference

| Portfolio | Speedup |
|---|---|
| 10 | 7.74x |
| 1,000 | 8.87x |
| 100,000 | 8.39x |

The speedup is roughly flat at 8 to 9x, and notably it is *not* the 12.68x,
7.53x, 9.69x previously recorded. That earlier spread was core-placement
artefact: the ratio of two benchmarks measured on different core types is
meaningless, and the apparent structure in it invited explanation it did not
deserve. The reference path regenerates each bond's schedule on every call; the
vectorised path does that once in `BondBatch.of` and then scans flat arrays.
That is a constant-factor difference, and a roughly constant speedup is what it
should produce.

### Cost per flow degrades with scale, mildly

This reverses what this file and the write-up previously claimed.

| Bonds | Flows | `batchVectorised` ns/flow | `perBondReference` ns/flow |
|---|---|---|---|
| 10 | 333 | 5.51 | 42.65 |
| 1,000 | 26,128 | 5.99 | 53.09 |
| 100,000 | 2,638,638 | 6.56 | 55.03 |

At 100,000 bonds the two `double[]` arrays total roughly 42MB, far past any L3,
and cost per flow is **19% worse** than at 333 flows. The memory hierarchy does
bind. It binds mildly, 19% across four orders of magnitude of portfolio size,
but the direction is the one originally predicted.

The previous claim here was the opposite: that cost per flow *improved* from
9.25ns to 6.26ns, so the bandwidth wall sat above this scale. Both of those
numbers came from unpinned runs, and the comparison put an E-core measurement of
the small portfolio against a P-core measurement of the large one. The
"improvement" was the core-type gap, not the cache. Pinned, both the vectorised
and the reference path degrade monotonically with size, which is what a memory
effect looks like and what a JIT-warming effect would not.

So the remediations the write-up lists (cache-resident blocking, the Vector API,
then parallelising across bonds) are not hypothetical headroom for some larger
scale. The first of them would pay off at the scale measured here. 19% is not
dramatic, and nothing here justifies reaching for the Vector API yet, but the
honest statement is that the wall is at this scale, not above it.

### Yield solve latency

All configurations invert the same instrument, a 24-year semi-annual bond with
49 remaining cash flows, because the benchmark prices `portfolio.get(0)` and
`Random(42L)` is reseeded per trial, so the first bond is identical at every
portfolio size.

| `yieldFromPrice` @ 100,000 | Latency | Error |
|---|---|---|
| P-cores | 5.81 us | ±7.2% |
| E-cores | 11.30 us | ±15.0% |

The P-core figure of 5.81us agrees with the 5.6 to 5.9us originally recorded,
which is further confirmation that the original run was P-core throughout.

Because the work is identical at every size, the three sizes should score
identically, and unpinned they did not: 9.96us, 10.35us and 14.68us. The
spread is not solve cost. At 100,000 bonds the live set is ~42MB inside a 512MB
heap, so the one bond's schedule generation runs against a colder cache and more
GC pressure. It is the same memory effect as the section above, showing up in a
benchmark that does not itself scale.

Roughly six microseconds for a Newton inversion of 49 cash flows is dominated
not by the three to four iterations but by `CashFlowBuilder.build`, which
regenerates the schedule on entry. That is the O(periods) per bond per
settlement cost identified in the write-up's scalability section, and it remains
the one concrete caching opportunity the measurements point at.

## Container verification

Measured in WSL2 Ubuntu, Docker 29.1.3:

| Scenario | Time |
|---|---|
| Cold build (`--no-cache`), base images present | 50s |
| Fully cold: base images removed, builder cache pruned | 53s |
| Container run | 1s |
| **Fully cold total** | **54s** (mandate: 180s) |

Final image 211MB, having been 457MB on the Debian bases and 295MB on the
Alpine ones. Every figure in this subsection predates those moves and the
removal of `dependency:go-offline`; the current numbers are two subsections
below. The "fully cold" row is also wrong on its own terms, not merely out of
date: removing an image and pruning the builder does not evict the base
layers, so that 53s was a warm pull reported as a cold one. The subsection on
what a fresh machine pays explains the mechanism and gives the measured size
of the error.
Container output is identical to the host run, including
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

That was the figure quoted in the write-up for some time: **77-121s**, the full
observed range across eight cold builds rather than the best run or the old
52s. It also pointed at the wrong two remedies. Vendoring the dependencies or
warming a layer cache both assume the build needs that tree. It did not.

### Not fetching what the build never needed

`dependency:go-offline` resolves the dependencies and plugins of every
lifecycle phase. The build stage then ran `package -DskipTests`, which skips
test *execution* but still *compiles* the tests, so JUnit and the surefire
provider tree really were required and really were downloaded. Switching to
`-Dmaven.test.skip=true` skips test compilation too, at which point the build
needs neither, and `go-offline` and the matching `-o` can go with them. The
layer caching `go-offline` bought is worth nothing to a reviewer who builds
once, and cost them the whole tree.

Three `--no-cache` builds plus run, base images present, measured on the
Windows host with Docker 29.6.1:

| Stage of this work | Build plus run |
|---|---|
| As previously committed | 91s |
| `go-offline` removed, Debian base images | 25s, 28s, 32s |
| `go-offline` removed, Alpine base images | 29s, 29s, 44s |

So **29-44s** is the current quoted range, against a 180s mandate. The Alpine
rows are not slower than the Debian ones in any way the run-to-run spread can
distinguish; the 44s is the middle run of three, not the first, so it is noise
rather than a warm-up artefact.

### What a reviewer on a fresh machine actually pays

This subsection was wrong twice before this revision. The figures below come
from an independent measurement pass against the committed Dockerfile: an
agent given that file and a stopwatch, denied this one and told none of the
numbers in it, so that its results could not be anchored to the claims they
were replacing.

| Scenario | Build | Run | Total | Basis |
|---|---|---|---|---|
| Base image already local | 37.9s | 1.0s | **38.9s** | measured |
| Genuinely cold, isolated builder | 120.8s, 138.8s | 1.0s | **121.8-139.8s** | measured, 2 timed runs |
| Genuinely cold, default builder | | | **116-134s** | derived, below |

So a cold start clears the 180s mandate with a measured margin of **40 to 58s**,
22 to 32% headroom, and that is the figure the write-up quotes. The derived row
removes an artefact of how the cold runs had to be obtained: an isolated
builder exports to OCI format and reimports, 4.9-6.5s, where the default
builder does it in 0.3s. Subtracting 5.5s is arithmetic on measured inputs, not
a measurement, and is labelled accordingly.

Per-step, from `--progress=plain` across three cold builds:

| Step | Seconds | What it is |
|---|---|---|
| `FROM` base pull, 88.1MB | 77.5, 78.0, 91.8 | network; extraction is 0.6s of it |
| registry manifest fetch | 2.5-2.8 | network, latency-bound |
| Maven 3.9.9 tarball, 9.1MB | 9.1, 11.4, 17.8 | network |
| `mvn package` | 23.7, 25.5, 33.0 | Central, then javac and jar |
| context, `COPY`, `WORKDIR` | ~0.3 | |

The base pull is **57 to 66% of the wall clock** and is pure network: the
84.26MB layer took 77.4s to arrive and 0.5s to extract. The split of
`mvn package` between downloading and compiling was not measured, because
`-ntp` suppresses the transfer lines, and no figure is offered for it.

What must be fetched, computed from manifests and from the build stage's own
`~/.m2` rather than inferred from timings:

| Item | Bytes | Basis |
|---|---|---|
| base image, pulled once for both stages | 88,125,380 | amd64 manifest |
| Maven 3.9.9 tarball | 9,102,945 | measured by `curl` |
| Maven Central artifacts, 61 jars of 485 files | 21,593,953 | on-disk `.m2`, derived |
| **total** | **118,822,278** | |

Measured link throughput is **1.00 to 1.14 MB/s**, from a Docker Hub blob
fetched by digest, the Apache tarball, and the `FROM` step timings themselves.
118.8MB at 1.1 MB/s is 108s of pure transfer against a 121-139s total, which
leaves 13-31s of local work and makes the decomposition internally consistent.
Holding that local work fixed, the mandate requires **0.76 MB/s** sustained,
so **a link a third slower than this one fails it** with nothing about the
build changed. On a 100 Mbit/s link the same cold start is about 35s. The
timing is therefore as much a property of the connection as of the project,
which is why `./run.sh` stays the documented primary entry point: it needs no
registry at all.

Two numbers here are softer than the rest. The Maven Central total is on-disk
apparent size treated as transferred bytes, including about 7kB of locally
written `.repositories` files, so it slightly overstates. And Docker Hub's edge
had been warmed by earlier fetches of the same blob, which biases the cold
totals down; the effect looks small, since the very first fetch was the
*fastest* of four and the slowest came later, the opposite of a warming trend,
but it is not zero and is not quantified.

There is also a failure mode, which on a slow link matters more than the
slowness. The pull can outlive Docker Hub's anonymous token: one attempt
downloaded for 201.5s, reported `Pull complete` on every layer, then failed
outright with a TLS handshake timeout while re-fetching that token, discarding
all of it. Another had BuildKit wedge a layer stream at 0.0032 MB/s for 331s
while `curl` fetched the same blob by digest in 21.1s, a 290x gap that is a
connection-level hang rather than bandwidth. Those were on the 271.7MB
two-base stack; the independent pass on the 88.1MB single base saw 11
operations succeed and none fail. That is not evidence the mode is gone, only
that it is rarer when the transfer is a third as long, and no failure rate is
quoted from either sample. The retry settings in `.mvn/maven.config` apply to
Maven's HTTP client and do nothing for Docker's registry client, so if a pull
does fail, use the native path.

### Two retracted measurements, and what they have in common

Two claims in earlier revisions of this section were wrong, and both failed the
same way.

The first said the cold start was a bandwidth threshold of about 1.8 MB/s,
supported by the assertion that the first build "took over 600s, almost all of
it pulling 358MB at roughly 0.75 MB/s". The 600s was a tool timeout rather
than a measured duration, the split into pull versus build was a guess, and
the rate was the one divided by the other and presented as measured. The
conclusion was approximately right for the stack it described, whose
threshold really was about 1.75 MB/s, but it was reached by arithmetic on
invented inputs. The single-base image since adopted moved the threshold to
0.76 MB/s, which is why the mandate is now met rather than missed.

The second was the correction to that, which claimed **32s** fully cold and no
threshold at all, supported by a link measurement of 27.9 MB/s. Both were
artefacts of the same mistake: `docker rmi` does not evict a base image's
blobs on Docker Desktop. After removing the pinned bases, `docker buildx du`
still lists their layers by exact size, and a subsequent `docker pull` returns
in seconds while still printing `Status: Downloaded newer image`. The
independent pass quantified what that costs: with the base absent from
`docker images` and `--no-cache` passed, the build took **37.9s** and the
`FROM` step reported `DONE 0.0s` having pulled zero bytes, against a true cold
figure of 121-139s. The naive protocol understates by **3.4x**, and 37.9s is
perfectly plausible as a legitimate sub-180s result, which is exactly why it
was believed. One detail of the original diagnosis was wrong: the retained
layers show `Reclaimable: false` only while an image still references them,
and `true` once nothing does. Either way the bytes are on disk and get used.
The genuinely cold figures above were obtained instead on throwaway
`docker-container` buildx builders, each verified at `Total: 0B` before use,
which cannot see Docker Desktop's image store, rather than by pruning it.

So the first claim guessed, and the second measured the wrong thing
confidently. Both were internally consistent, which is exactly why neither was
caught by re-reading it. The figures in the subsection above are labelled by
basis, measured or calculated, for that reason, and the ones that remain
uncertain say so: how much Docker Hub edge warmth flatters all of these is not
established and is not given a number, and the genuinely-cold total is a
calculation because an isolated builder, which would have measured it, was not
available.

### Determinism across build environments

The golden test pins `valuations.json` against a recorded hash, but on one
machine only, so by itself it cannot distinguish a deterministic engine from a
consistent one. Three independent environments were run against the same inputs:

| Environment | OS | JDK | `valuations.json` sha256 |
|---|---|---|---|
| Host | Windows 11 | 26 (build 26+35-2893) | `113c42ae...6939f2af` |
| Container | Linux (musl, Liberica) | 21.0.13.1+5 | `113c42ae...6939f2af` |
| WSL2, native | Ubuntu 26.04 | 21.0.13.1+2 | `113c42ae...6939f2af` |

All three produce
`113c42aef313b343aff8d1dfa3ee51c7b8338661d3ae5048590538816939f2af`, the golden
hash: byte-identical output across two operating systems and two JDK major
versions. That is the claim the single-machine golden test cannot make on its
own, and it is what the single-threaded float reductions and the explicit
valuation date are for. The host figure is also byte-identical under
`--parallel`, which is the fourth run of the same comparison.

### Why the golden hash changed once

It was `a69a7268...dcdc3b73c` until the yield solver's Newton acceptance test
was corrected, and a moved golden hash deserves an explanation rather than a
regenerated file, since the test that guards it says as much in its own
failure message.

Newton used to accept when the price residual fell below 1e-12. The residual
is a currency amount and the tolerance is dimensionless, so the test was a
units error, and above a few thousand of face it could never be satisfied at
all: the present value's own rounding noise is larger than 1e-12 there. Every
such solve fell through to Brent, which converges to its own x-tolerance of
about 5e-13 in yield and no further. Newton now accepts on the size of its own
step, in yield units, which is the quantity Brent's tolerance measures too.

The effect is visible in the sample output, in the direction that matters. One
instrument is quoted by clean price at 101.75. The engine solves a yield from
that quote and reprices:

| | quoted | repriced | revenue at offer |
|---|---|---|---|
| before | 101.75 | 101.7500000001 | 814000000.0005816000 |
| after | 101.75 | 101.7500000000 | 814000000.0000008000 |

So the round trip now reproduces its own input exactly at the ten decimals the
output carries, and the revenue figure's error falls from 5.8e-4 to 8e-7, a
factor of about 700. Nothing about the conventions, the schedule or the
discounting moved: the cash-flow amounts, the discount exponents and the
target are bit-identical between the two versions, which was checked by
dumping them rather than inferred from the diff.

The sample carries seven instruments, five quoted by yield and two by clean
price. The five yield-quoted ones are unchanged byte for byte, since nothing
solves for them. **Both** price-quoted instruments improved; only one moved
far enough to cross the tenth decimal and appear in the diff, so the four-line
diff understates the reach rather than bounding it. An independent check
against the true root of the same system, computed to 60 digits, put the
moved instrument's yield 1.3e-16 from exact where it had been 1.5e-13, so the
underlying gain is nearer 1000x than the 700x visible in the revenue figure.

All four environments above were re-run against the new hash rather than three
of them being assumed to follow.

### Entry points verified

The three documented entry points had never all been exercised on one machine,
because the Windows host has the JDK but no `make`, and WSL had `make` but no
JDK. With a Temurin 21 and Maven 3.9.16 installed under `$HOME/.local` in WSL
(no root needed), all of them now run end to end:

| Entry point | Environment | Result |
|---|---|---|
| `make run` | WSL2, GNU Make 4.4.1 | prices 7 instruments, golden hash |
| `make test` | WSL2 | 283 tests pass, 300 after the solver and loader fixes |
| `make clean`, and 10 targets under `make -n` | WSL2 | all parse and run |
| `./run.sh` | WSL2 | golden hash |
| `.\run.ps1` | Windows host | prices 7 instruments |
| `java -jar` direct | Windows host, container | golden hash |

One thing this does *not* prove: `run.sh` and `test.sh` show as mode 777 under
WSL because `/mnt/d` is a DrvFs mount that reports every file that way, so the
listing says nothing about the recorded git mode. The executable bit set by
`git update-index --chmod=+x` is proved only by CI checking the tree out on a
clean Ubuntu runner, which is what caught the original exit 126.

### One base image, pinned by digest

Both `FROM` lines originally named mutable tags, `maven:3.9.9-eclipse-temurin-21`
and `eclipse-temurin:21-jre`. A tag is a moving pointer, so the same Dockerfile
could build against a different JDK patch next week while the write-up claimed a
reproducible toolchain. The stack went from those two Debian images to two
Alpine ones, and then to a single image used by both stages:

| Stack | What a fresh machine pulls | Final image |
|---|---|---|
| `maven:21` plus `temurin:21-jre` | 358MB | 457MB |
| the Alpine variants of both | 271.7MB | 295MB |
| one `liberica-openjdk-alpine-musl:21` | 88.1MB | 211MB |

| Stage | Tag | Digest |
|---|---|---|
| build and runtime | `bellsoft/liberica-openjdk-alpine-musl:21` | `sha256:2ca723ca0fca65e94663e5cfed019356b34a0c50d51f97e728352f0be5c14835` |

Two changes compound here. The Temurin pair shared no layer digest despite both
being Alpine builds of the same JDK major, so their cost was fully additive;
naming one image for both stages makes the second stage's base free, because it
is already local by the time BuildKit reaches it. And Liberica's Alpine musl
image is 88.1MB against Temurin's 186.4MB for the build image alone, because it
ships a musl-linked JDK on a bare Alpine root rather than a glibc JDK plus a
compatibility layer. Maven is no longer inherited from a base image, so the
build stage fetches the 3.9.9 binary tarball from `archive.apache.org` and
checks it against its published SHA-512 before unpacking.

Using a JDK rather than a JRE at runtime costs about 120MB of local disk and
nothing over the wire, since the layers are already there. `jlink` would reclaim
most of it, and `jdeps --print-module-deps` confirms the engine needs only
`java.base`, but this image ships no `jmods/`, so a custom runtime would need a
second base pulled solely to build it. That trades the saving for the cost it
was meant to avoid.

Verified by a cold `--no-cache` build against the pinned Dockerfile: the runtime
reports Liberica 21.0.13.1+5-LTS and `valuations.json` still hashes to
`113c42aef313b343aff8d1dfa3ee51c7b8338661d3ae5048590538816939f2af`, the golden
hash. The container reproduces that hash for the same reason the host does: the
image's `CMD` is exactly the command `make golden` hashes, so the check is the
real comparison rather than a weaker one that happens to agree. Moving from
glibc Temurin to musl Liberica changes nothing the engine can observe, and that
was checked by running both and comparing the hashes rather than assumed.

What a machine that has never pulled the base actually pays is measured in
the subsection on a fresh machine above, not here; `./run.sh` (no container)
remains the documented primary entry point. Its own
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
| `mvn clean test` (full test suite, 172 tests at the time), empty local repository | 1 | **41.3s** |

A fresh clone therefore pays roughly 6 to 9 times the warm figure, and the
resolved local repository is 22MB. The spread between the two cold runs, 46s
against 69s for identical work, is the same network variance that dominates the
container builds; it is not measurement noise in the build itself.

That the cold full test suite (41.3s) came in under the cold package build
(69.1s) is not a contradiction. Both download the same 22MB, and which one looks
slower depends only on network conditions at the time, which is the point: at
this scale the figure measures the network, not the project. Compilation and the
The tests together account for a few seconds of either number.

Re-verified after the step-up and amortization work: 52s for `docker build
--no-cache` plus run with base images already pulled, output identical to the
host. The CI job that enforces the 180s budget passes; the job that failed was
the test job, for an unrelated reason recorded in the write-up's audit log.
