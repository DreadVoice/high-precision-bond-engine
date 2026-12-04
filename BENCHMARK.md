# Benchmark run — four supplied instruments

Settlement date **2026-12-07** for all four. No market quotes were supplied, so
plausible yields were used; the invariants hold at any yield.

```sh
java -jar target/bond-engine-1.0.0.jar \
  --termsheets tests/resources/benchmark/termsheets.csv \
  --marketdata tests/resources/benchmark/marketdata.csv \
  --valuation-date 2026-12-07 --out out/benchmark
```

## Results

| Instrument | Clean | Accrued | Dirty | YTM % | Mac.Dur | Mod.Dur | DV01 | Convexity |
|---|---|---|---|---|---|---|---|---|
| `INE002A08534` Reliance 7.75% 2028 | 99.791674 | 0.470994 | 100.262668 | 7.9000 | 1.3839 | 1.3313 | 0.013348 | 2.4528 |
| `IN0020220151` GoI 7.26% GS 2033 | 100.674766 | 2.440167 | 103.114933 | 7.1200 | 4.9639 | 4.7932 | 0.049425 | 28.7710 |
| `INE115A07QW1` Zero-coupon 2027 | 96.834883 | 0.000000 | 96.834883 | 6.8000 | 0.4889 | 0.4578 | 0.004433 | 0.6382 |
| `INE238A08468` Axis Bank Tier-II | — | — | — | — | — | — | — | — |

Prices are per 100 of face value. All runtime invariants passed: `clean +
accrued == dirty`, price/yield round-trip under 1e-9, price strictly decreasing
in yield.

## Independent verification

Every figure above was reproduced by a **from-scratch calculation that shares no
code with the engine**, to avoid the failure mode where an implementation is
only ever checked against itself. All values match to every displayed decimal.

| Check | Derivation | Both agree |
|---|---|---|
| Reliance accrued | ACT/365F, 22 of 181 days elapsed; `3.875 × 22/181` | `0.470994` |
| Reliance dirty | 3 remaining coupons, exponents `0.878453, 1.878453, 2.878453` at `g = 1.0395` | `100.262668` |
| GoI accrued | 30E/360, elapsed `121/360`, period `180/360`; `3.63 × 121/180` | `2.440167` |
| GoI dirty | 13 remaining coupons | `103.114933` |
| Zero-coupon price | ACT/360, `176/360 = 0.488889` years; `100 × 1.068^−0.488889` | `96.834883` |
| Zero-coupon duration | equals time to maturity by construction | `0.488889` |

Worth noting on the Reliance bond: its `MODIFIED_FOLLOWING` convention does
shift payment dates, but under street-convention yield pricing the discount
exponents are counted in coupon periods, so adjustment does not move the price.
It would move a curve-discounted price, which is why the engine keeps accrual
and payment dates separate.

## Gap found: `INE238A08468` (Axis Bank Tier-II) cannot be represented

This instrument is labelled a "Step-Up / Amortizing Test" and it is exactly
that. The engine rejects it, because `TermSheet` cannot express either feature:

**1. Step-up coupon.** The instrument carries a `coupon_schedule` — 8.10% to
2027-01-10, then 8.65% to maturity. `TermSheet` holds a single scalar
`couponRate`.

**2. Amortizing principal.** 50% of principal repays on 2028-01-10 and 50% on
2029-01-10. Two consequences the current cash-flow builder gets wrong by
construction: principal is assumed to repay entirely on the final period, and
coupons are computed on full face value throughout. After the first
amortization the outstanding notional halves, so every subsequent coupon must
be computed on the reduced balance.

This is a genuine scope gap, not a configuration problem. Required changes:

- `TermSheet`: replace scalar `couponRate` with a coupon schedule (a single-entry
  schedule being the ordinary fixed-rate case), plus an optional amortization
  schedule.
- `CashFlowBuilder`: track outstanding notional through the schedule; compute
  each coupon on the balance outstanding during its accrual period; emit
  principal on each amortization date rather than only at maturity.
- New invariants to assert: amortization percentages sum to exactly 1.0;
  outstanding notional is monotonically non-increasing and reaches exactly zero
  at maturity; sum of principal cash flows equals face value exactly; a
  single-entry coupon schedule with no amortization reproduces the current
  fixed-rate results bit-for-bit (a regression guard on the refactor).
- Weighted-average life becomes a distinct measure from maturity for an
  amortizing bond, and duration must be computed on the actual declining balance.

Given that the supplied test set deliberately includes this case, and that the
challenge promises out-of-sample data, this is treated as required scope rather
than an extension.

## Container verification

Measured in WSL2 Ubuntu, Docker 29.1.3:

| Scenario | Time |
|---|---|
| Cold build (`--no-cache`), base images present | 50s |
| Fully cold: base images removed, builder cache pruned | 53s |
| Container run | 1s |
| **Fully cold total** | **54s** (mandate: 180s) |

Final image 457MB. Container output is identical to the host run, including
`GOI-8-2029` pricing to exactly `100.000000` — the par invariant holds across
build environments, which is the point of pinning the toolchain.

Note that a re-pull on a slower network would add to the 53s figure; the margin
to the mandate is roughly 3x, and `./run.sh` (no container, ~4s) remains the
documented primary entry point.
