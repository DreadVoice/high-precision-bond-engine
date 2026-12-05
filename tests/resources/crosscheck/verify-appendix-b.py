"""Independently check whether Treasury's published auction price follows the
simple-interest fractional-period form (31 CFR 356 App. B) or the compounded
textbook form. Written from the formulas, not from anyone else's code.
"""
import json
import pathlib
import urllib.request
from datetime import date

SC = pathlib.Path(r'C:\Users\akash\AppData\Local\Temp\claude\s\428896672139\scratchpad')


def fetch(cusip):
    url = ("https://www.treasurydirect.gov/TA_WS/securities/search"
           "?cusip=%s&format=json" % cusip)
    with urllib.request.urlopen(url, timeout=60) as r:
        return json.loads(r.read().decode('utf-8'))


def d(s):
    return date(int(s[0:4]), int(s[5:7]), int(s[8:10]))


def add_months(dt, n):
    y, m = dt.year, dt.month + n
    y += (m - 1) // 12
    m = (m - 1) % 12 + 1
    dd = dt.day
    while True:
        try:
            return date(y, m, dd)
        except ValueError:
            dd -= 1


def schedule(dated, maturity):
    """Semi-annual coupon dates, generated backwards from maturity."""
    out = []
    t = maturity
    while t > dated:
        out.append(t)
        t = add_months(maturity, -6 * (len(out)))
    return sorted(out)


def price_both(settle, dated, maturity, rate, y, f=2):
    """Return (compounded_clean, simple_clean, accrued)."""
    coupons = [c for c in schedule(dated, maturity)]
    future = [c for c in coupons if c > settle]
    prev = max([c for c in coupons if c <= settle], default=dated)
    nxt = future[0]

    days_period = (nxt - prev).days
    days_accrued = (settle - prev).days
    w = (days_period - days_accrued) / days_period   # remaining fraction

    c = 100.0 * rate / f
    i = y / f

    # Compounded fractional period.
    pv_comp = 0.0
    for k, cd in enumerate(future, start=1):
        cf = c + (100.0 if cd == maturity else 0.0)
        pv_comp += cf / (1.0 + i) ** (w + k - 1)

    # Appendix B: compound whole periods, then discount the stub simply.
    pv_simple = 0.0
    for k, cd in enumerate(future, start=1):
        cf = c + (100.0 if cd == maturity else 0.0)
        pv_simple += cf / (1.0 + i) ** (k - 1)
    pv_simple = pv_simple / (1.0 + i * w)

    accrued = c * days_accrued / days_period
    return pv_comp - accrued, pv_simple - accrued, accrued, days_accrued, days_period


CUSIPS = ['912810UW6', '912810UV8', '91282CQB0', '912810UT3']

print("%-11s %-10s %-10s %8s %10s   %12s %12s %12s" % (
    "CUSIP", "settle", "dated", "accr.d", "published", "compounded", "App.B", "better"))
print("-" * 108)

rows = []
for cusip in CUSIPS:
    try:
        recs = fetch(cusip)
    except Exception as e:
        print("%-11s fetch failed: %s" % (cusip, e))
        continue
    if not recs:
        print("%-11s no record" % cusip)
        continue
    for r in recs:
        try:
            settle = d(r['issueDate'])
            dated = d(r['datedDate'])
            mat = d(r['maturityDate'])
            rate = float(r['interestRate']) / 100.0
            y = float(r['highYield']) / 100.0
            pub = float(r['highPrice'])
        except (KeyError, TypeError, ValueError):
            continue
        comp, simp, accr, da, dp = price_both(settle, dated, mat, rate, y)
        e_comp = abs(comp - pub)
        e_simp = abs(simp - pub)
        better = "App.B" if e_simp < e_comp else "compound"
        print("%-11s %-10s %-10s %4d/%-4d %10.6f   %12.6f %12.6f %12s" % (
            cusip, settle, dated, da, dp, pub, comp, simp, better))
        print("%-11s %58s err_comp=%.2e  err_AppB=%.2e" % ("", "", e_comp, e_simp))
        rows.append((cusip, da, e_comp, e_simp))

print()
mid = [r for r in rows if r[1] > 0]
on = [r for r in rows if r[1] == 0]
if on:
    print("settling ON a coupon date (%d): max err compounded=%.2e  App.B=%.2e" % (
        len(on), max(r[2] for r in on), max(r[3] for r in on)))
if mid:
    print("settling MID-period  (%d): max err compounded=%.2e  App.B=%.2e" % (
        len(mid), max(r[2] for r in mid), max(r[3] for r in mid)))
