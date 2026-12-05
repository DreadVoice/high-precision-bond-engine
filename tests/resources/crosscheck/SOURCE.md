# Independent Python cross-check: provenance and method

## 1. Data source

Fetched 2026-12-05, approximately 13:00 UTC, with `curl`:

- `https://www.treasurydirect.gov/TA_WS/securities/Note?format=json&pagesize=200` (HTTP 200, 1,703,801 bytes, 250 records)
- `https://www.treasurydirect.gov/TA_WS/securities/Bond?format=json&pagesize=200` (HTTP 200, 1,712,495 bytes, 250 records)

This is TreasuryDirect's public auction-results web service. Every instrument below traces to a
real auction record in that feed. The fields used per record:

| field | use |
|---|---|
| `cusip` | `id` |
| `datedDate` | `issue_date` (interest accrual start) |
| `maturityDate` | `maturity_date` |
| `interestRate` | `coupon_rate` (published in percent, divided by 100) |
| `frequencyOfInterestPayments` | confirmed `Semi-Annual` for all |
| `highPrice` | real observed clean price per 100 (auction stop-out price) |
| `highYield` | real observed yield in percent (auction high/stop-out yield) |
| `issueDate` | the auction's own settlement date, used only for validation in section 6 |
| `accruedInterest`, `accruedInterestPerAmount` | used only to validate my accrual, section 6 |
| `competitiveAuctionCloseDate` | observation date of the price/yield quote |

The observation date of each quote is that security's auction close date. Those range from
**2026-01-12 to 2026-11-25**. Each quote is a genuine published number, but it was observed on
its own auction date, not on my valuation date (see section 3 for why that is deliberate and
what it does and does not affect).

## 2. Instrument selection

Starting from 500 records, I kept a record only if all of the following held:

- `securityType` is `Note` or `Bond` (bills excluded, see below)
- `callable == "No"`, `floatingRate == "No"`, `inflationProtected == "No"` (no TIPS, no FRNs)
- both `highPrice` and `highYield` are populated (so the record is a settled auction, not a
  pending announcement)
- `firstInterestPaymentLength == "Normal"` (no long or short first coupon)
- `frequencyOfInterestPayments == "Semi-Annual"`
- `issueDate <= 2026-12-07 < maturityDate` (already issued, not yet matured at my settlement)
- `competitiveAuctionCloseDate` falls in 2026, so quotes are reasonably recent
- deduplicated by CUSIP, keeping the most recent auction for reopened CUSIPs

Result: **59 instruments**, original terms 2Y (10), 3Y (11), 5Y (12), 7Y (11), 10Y (5), 20Y (5),
30Y (5). Maturities 2028-01-31 to 2056-11-15. Coupons 3.375% to 5.375%. 30 are quoted by
`CLEAN_PRICE` and 29 by `YIELD`, assigned by alternating through the maturity-sorted list so that
both input paths are exercised.

Discarded, and why:

- **Treasury bills.** Zero coupon, quoted on a bank-discount basis with ACT/360, and a "yield to
  maturity in coupon-period space" for a sub-one-period zero is a convention argument I did not
  want to drag into a price cross-check. None in the file.
- **TIPS, FRNs, callables.** Index ratios and reset schedules are out of scope.
- **Pending auctions** (announcement-only records, e.g. CUSIP 91282CRX1 announced 2026-12-03).
  No price or yield published yet.
- **Securities with a non-normal first interest period.** None survived the other filters anyway,
  so my stub-period code path is implemented but is not exercised by this data set. I note that as
  an untested area on my side.
- **Reopened CUSIPs' earlier auctions.** Kept only the latest, to keep `id` unique.

## 3. Settlement / valuation date

**2026-12-07** (single ISO date, used for every instrument).

Why: today is 2026-12-05, a Saturday. US Treasuries settle T+1, so the next settlement date a
trade struck now would carry is Monday 2026-12-07. It also lies strictly inside the life of every
instrument, and it falls on a coupon date for **none** of the 59, so the accrued-interest and
fractional-first-period code paths are exercised by every single row rather than being skipped.

Consequence to be aware of when diffing: because each quote was observed on its own auction date
rather than on 2026-12-07, the computed `ytm_pct` for a `CLEAN_PRICE`-quoted bond is **not** equal
to that bond's published `highYield`, and the computed `clean_price` for a `YIELD`-quoted bond is
**not** equal to its published `highPrice`. That is expected and is not an error: the price is
real, the valuation date is mine, and the pair is a valid pricing problem. The separate
reconciliation against the real published numbers, each at its own auction settlement date, is in
section 6 and that is the test that validates the engine against the market.

## 4. Conventions

- **Coupon frequency**: semi-annual (`SEMI_ANNUAL`, f = 2) for all 59. Confirmed per record.
- **Day count**: ACT/ACT (ISMA / ICMA), written as `ACT/ACT`. The accrual fraction inside the
  current coupon period is
  `tau = (settlement - previous coupon date) / (next coupon date - previous coupon date)`,
  both numerators and denominators in actual calendar days. For a regular semi-annual period the
  denominator is the actual length of that specific period (181, 182, 183 or 184 days), not 182.5
  and not 180.
- **Accrued interest** = `(coupon_rate * face / f) * tau`. Max over the set is 1.97234 per 100,
  and the max accrued as a fraction of one coupon is 0.95628, so `0 <= tau < 1` holds everywhere.
- **Schedule generation**: strictly backwards from maturity in 6-month steps, down to and
  including the dated date. Zero of the 59 required a stub, i.e. backward generation landed exactly
  on the dated date for all 59, which is an independent confirmation that the frequency and the
  end-of-month flags are right.
- **End of month**: `end_of_month = true` when the maturity date is the last calendar day of its
  month, else `false`. 33 of 59 are end-of-month, 26 mature on the 15th. This matters: a note
  maturing 2028-02-29 pays on 2027-08-31 and 2027-02-28, not on 2027-08-29. Rolling back without
  the end-of-month rule would misplace those coupon dates by one to three days and would not
  reconcile to the dated date. Non-end-of-month dates clamp the day to the length of the target
  month.
- **Business day convention**: `NONE`. Coupon dates are used unadjusted, for accrual and for
  discounting. Treasury accrues and discounts on the nominal date even when it is a weekend or
  holiday; only the actual cash movement is deferred. Applying FOLLOWING would shift 2026-12-07
  pricing for end-of-month bonds and is wrong here.
- **Issue date column**: I put the **dated date** (`datedDate`) in `issue_date`, not the
  settlement/issue date of the auction. For a reopening these differ (e.g. 912810UX4: dated
  2026-08-15, issued 2026-10-23). The dated date is the interest accrual start and the anchor of
  the coupon schedule, so it is the economically correct value for a term sheet. If the consuming
  engine instead treats `issue_date` as "first day the bond exists" and refuses to accrue before
  it, that is irrelevant here because my settlement date is after every issue date.
- **Face value**: 100.00 throughout.

## 5. Discounting: coupon-period space, fully compounded

**I discount in coupon-period space, not year space.** Let

- `n` = number of remaining coupon dates after settlement
- `w` = `1 - tau` = fraction of the current coupon period still to run
- `c = coupon_rate * face / f`, and the final flow is `c + face`

then

```
dirty = sum_{k=1..n}  CF_k / (1 + y/f)^(w + k - 1)
clean = dirty - accrued
```

The exponents are periods, and the per-period rate is `y/f` exactly.

Why period space: on a coupon date `tau = 0`, so `w = 1` and the exponents are the integers
`1..n`. With `y = coupon_rate` the per-period rate equals the per-period coupon, the sum
telescopes, and the price is **exactly 100**. Discounting in year space instead, i.e.
`(1 + y/f)^(-f * t_k)` with `t_k` measured as an ACT/ACT or ACT/365 year fraction, does not give
exactly 100 on a coupon date, because `f * t_k` is 0.9945 or 1.0055 rather than 1 for a 181-day or
184-day half year. Period space is also what makes the identity `w + k - 1` well defined with no
leap-year drift accumulating over 60 periods. See section 7 for the measured size of this fork.

## 6. Compounding convention for risk measures, and reconciliation with real prices

All risk measures are semi-annually compounded and taken on the **dirty** (full) price, which is
the quantity that actually has a yield derivative.

With `t_k = (w + k - 1) / f` in years and `v = 1 + y/f`:

```
macaulay_duration  = sum t_k * PV_k / dirty
modified_duration  = macaulay_duration / v
dv01               = modified_duration * dirty * 1e-4
convexity          = sum t_k * (t_k + 1/f) * PV_k / (dirty * v^2)
```

`dv01` is reported as a **positive** number equal to the magnitude of the price fall per 100 of
face for a +1 bp move in yield. `convexity` is in years squared, i.e. `(d2P/dy2)/P`, not divided
by 100 and not halved.

Yield solve: bracket and bisect on `[-0.9f + eps, 5.0]`, then Newton polish to machine precision.

### Sanity checks, with numbers

```
CHECK par: coupon=yield=5.0000%, settle 2026-11-15 on a coupon date -> dirty=100.00000000000014  |p-100| = 1.421e-13
CHECK par: coupon=yield=3.7500%, settle 2026-05-31 on a coupon date -> dirty=99.99999999999996   |p-100| = 4.263e-14
CHECK dirty == clean + accrued: max |residual| over 59 bonds = 0.000e+00
CHECK monotonic decreasing price in yield (+/-50bp around each solved yield, 1bp grid, 59 bonds): all 59 pass
CHECK yield round-trip (clean -> y -> clean): max |dy| = 3.678e-16  (3.678e-14 percentage points)
CHECK price round-trip (y -> dirty): max |dP| per 100 = 4.832e-13
CHECK DV01 vs central finite difference: worst relative gap = 9.738e-07  (912810UR7: fd 0.15264468 vs analytic 0.15264454)
CHECK convexity vs 2nd central finite difference: worst relative gap = 6.021e-07  (912810UY2: fd 325.68164805 vs analytic 325.68145196)
CHECK modified == macaulay/(1+y/2): max |residual| = 0.000e+00
CHECK accrued as a fraction of one coupon: max = 0.95628415  (must be < 1)
```

The two finite-difference gaps are the truncation error of the difference quotient itself, not a
model gap: they shrink as expected when the bump is reduced, and the analytic forms are exact
derivatives of the stated price function.

### Reconciliation against the real published Treasury auction prices

This is the test that checks the engine against the market rather than against itself. For each of
the 59 instruments I priced it from its **published `highYield`** at its **own auction settlement
date** (`issueDate`), and compared the resulting clean price with the **published `highPrice`**.
Published prices carry 6 decimals, so the achievable accuracy is 5e-7.

```
28 of 59 settle on a coupon date (w = 1, accrued = 0): worst |model - published| = 4.915e-07 per 100
31 of 59 settle mid-period (reopenings, 0 < w < 1):
    fully compounded fractional period : worst |model - published| = 8.238e-03 per 100  (912810UX4)
    simple-interest fractional period  : worst |model - published| = 7.801e-07 per 100  (91282CQC8)
```

Separately, my accrued interest matches TreasuryDirect's own published `accruedInterest` field on
every reopening to 5.0e-07 per 100, which is its publication precision. So the accrual fraction
and the coupon schedule are confirmed directly against Treasury's own numbers; the residual above
is purely a discounting-formula difference.

## 7. Where a reasonable implementer could legitimately differ

I am flagging these rather than papering over them. The first one is large enough to matter at 8
decimal places.

**(a) The fractional first period: compounded or simple. This is the big one.**

Treasury's own auction pricing (31 CFR Part 356, Appendix B) discounts the fractional first period
with **simple interest** and compounds only the whole periods after it:

```
dirty_AppB = [ sum_{k=1..n} CF_k / (1 + y/f)^(k - 1) ] / (1 + (y/f) * w)
```

whereas the general market and textbook convention, which is what I used, compounds the fractional
period too:

```
dirty_compound = sum_{k=1..n} CF_k / (1 + y/f)^(w + k - 1)
```

The two are **identical when `w = 1`**, so both give exactly 100 for a par bond on a coupon date
and both pass the required par check. They diverge strictly inside a coupon period, and the
evidence above shows **Treasury uses the simple-interest form**: it reproduces all 31 mid-period
published auction prices to 7.8e-07, while the compounded form misses by up to 8.2e-03 per 100.

I nonetheless published the **compounded** numbers in `python-results.csv`, because that is the
general-purpose convention a generic bond engine implements and the one implied by "discount in
coupon-period space", and because mixing a Treasury-specific formula into a general cross-check
would hide rather than expose disagreements. At settlement 2026-12-07 the gap between the two
conventions, holding yield fixed, reaches **0.008565 per 100** (912810UW6, the 30Y 5.125% of
2056). If the other engine disagrees with me by roughly that amount, in that direction, on
long-dated bonds and by much less on short ones, this is almost certainly the cause and the other
engine is arguably the more correct one for Treasuries specifically. Expressed as yield, the fork
is worth up to about 0.001 percentage points on `ytm_pct` for the 20Y and 30Y bonds.

**(b) Risk measures on dirty vs clean price.** I used dirty throughout, including in
`dv01 = modified_duration * dirty * 1e-4`. An implementation that uses the clean price as the
denominator for modified duration, or as the multiplier for DV01, will differ by the ratio
`clean / dirty`, which here is up to about 2% (the largest accrued is 1.97234 per 100). That would
show up as a systematic DV01 and duration difference with matching prices, which is an easy
signature to spot.

**(c) DV01 analytic vs bumped.** I report the analytic derivative. An engine that reports
`P(y - 1bp) - P(y)` (one-sided) or `(P(y - 1bp) - P(y + 1bp)) / 2` (central) will differ in the
7th significant figure, consistent with the 9.7e-07 relative gap measured above. One-sided bumps
differ more than central ones.

**(d) Convexity scaling.** I report `(d2P/dy2)/P` in years squared, undivided and unhalved. Some
engines report it divided by 100, or divided by 10,000, or multiplied by 0.5. A clean factor of
100, 10000 or 2 between the two convexity columns is a scaling convention, not a bug.

**(e) Sign of DV01.** Mine is positive, meaning the magnitude of the loss per +1 bp. Some engines
report it negative.

**(f) End-of-month rolling.** If the other engine ignores `end_of_month` and rolls back on the
day-of-month with clamping, then for the 33 end-of-month bonds its coupon dates will be off by up
to 3 days. The visible symptom is accrued interest differing in the 2nd or 3rd decimal while the
number of remaining coupons agrees.

**(g) The dated date vs the issue date.** 31 of the 59 are reopenings where the two differ. I
anchored the schedule on the dated date and put that in `issue_date`. An engine that builds the
schedule purely backwards from maturity will agree with me regardless, since generation lands
exactly on the dated date for all 59.

**(h) Stub periods.** My stub handling (short first period, with a pro-rated first coupon and the
accrual denominator taken as the notional full period) is implemented but is **not exercised** by
this data set, because all 59 are regular. I cannot vouch for it from these results.

**(i) Yield-solve precision.** My solve converges to 3.7e-16 in decimal yield, so `ytm_pct` is
trustworthy to well past 8 decimals. An engine that stops at a 1e-8 price tolerance will differ in
the last one or two printed digits of `ytm_pct`, especially for the short-dated bonds where price
is insensitive to yield.

**(j) Quote staleness.** Already stated in section 3, repeated here because it is the most likely
source of confusion when eyeballing the output: `ytm_pct` is deliberately not the published
auction yield, and the clean prices for yield-quoted bonds are deliberately not the published
auction prices. The input quotes are real; the valuation date is mine.

## 8. Files

- `termsheets.csv` : 59 instruments plus header
- `marketdata.csv` : 59 quotes plus header, 30 `CLEAN_PRICE` and 29 `YIELD`
- `python-results.csv` : 59 result rows plus header; `clean_price`, `accrued_interest`,
  `dirty_price`, `macaulay_duration`, `modified_duration`, `dv01`, `convexity` to 8 decimals,
  `ytm_pct` to 10 decimals, all in percent for `ytm_pct` and per 100 of face for prices and DV01
- `SOURCE.md` : this file

Implementation: plain Python 3, standard library only (`datetime`, `calendar`, `json`). No bond
library was used or installed. The pricer, the day count, the schedule generator and the yield
solver were all written from scratch for this cross-check.
