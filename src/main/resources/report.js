(function () {
  "use strict";

  var el = document.getElementById("report-data");
  var table = document.getElementById("portfolio");
  var wrap = document.getElementById("portfolio-wrap");
  if (!el || !table || !wrap || !table.tBodies.length) {
    return;
  }

  var data;
  try {
    data = JSON.parse(el.textContent);
  } catch (e) {
    return;
  }

  var list = (data && data.instruments) || [];
  var rows = [].slice.call(table.tBodies[0].rows);
  if (!list.length || rows.length !== list.length) {
    return;
  }

  var curve = {};
  var supplied = (data && data.curve) || [];
  for (var c = 0; c < supplied.length; c++) {
    curve[supplied[c].bondId] = supplied[c];
  }

  var PLOT_X = 62, PLOT_Y = 18, PLOT_W = 596, PLOT_H = 184;
  var SVG_W = 700, SVG_H = 248;
  var CURVE_POINTS = 61, YIELD_WINDOW = 0.03;
  var MINUS = "−";

  function fixed(v, dp) {
    return v.toFixed(dp);
  }

  function signed(v, dp) {
    if (v > 0) {
      return "+" + v.toFixed(dp);
    }
    if (v < 0) {
      return MINUS + Math.abs(v).toFixed(dp);
    }
    return v.toFixed(dp);
  }

  function signClass(v) {
    return v > 0 ? "pos" : v < 0 ? "neg" : "";
  }

  function dirtyFromYield(ins, y) {
    var m = ins.periodsPerYear;
    var growth = 1 + y / m;
    var flows = ins.flows;
    var pv = 0;
    for (var k = 0; k < flows.length; k++) {
      pv += flows[k][1] * Math.pow(growth, -flows[k][2]);
    }
    if (ins.stub === "SIMPLE") {
      var i = y / m;
      var w = flows[0][2];
      pv *= Math.pow(1 + i, w) / (1 + i * w);
    }
    return pv * 100 / ins.faceValue;
  }

  function svgEl(name, attrs) {
    var node = document.createElementNS("http://www.w3.org/2000/svg", name);
    for (var key in attrs) {
      if (Object.prototype.hasOwnProperty.call(attrs, key)) {
        node.setAttribute(key, attrs[key]);
      }
    }
    return node;
  }

  function chart(ins) {
    var centre = ins.yieldToMaturity;
    var lo = Math.max(0.0005, centre - YIELD_WINDOW);
    var hi = centre + YIELD_WINDOW;
    var ys = [], ps = [], pMin = Infinity, pMax = -Infinity, i, p;

    for (i = 0; i < CURVE_POINTS; i++) {
      var y = lo + (hi - lo) * i / (CURVE_POINTS - 1);
      p = dirtyFromYield(ins, y) - ins.accruedInterest;
      ys.push(y);
      ps.push(p);
      if (p < pMin) { pMin = p; }
      if (p > pMax) { pMax = p; }
    }

    var pad = Math.max(1e-6, (pMax - pMin) * 0.08);
    var yLo = pMin - pad, yHi = pMax + pad;
    var sx = function (v) { return PLOT_X + (v - lo) / (hi - lo) * PLOT_W; };
    var sy = function (v) { return PLOT_Y + (yHi - v) / (yHi - yLo) * PLOT_H; };

    var svg = svgEl("svg", {
      viewBox: "0 0 " + SVG_W + " " + SVG_H,
      role: "img",
      "aria-label": "Clean price for " + ins.id + " falls from " + fixed(pMax, 4) + " to "
        + fixed(pMin, 4) + " as yield rises from " + fixed(lo * 100, 2) + " to "
        + fixed(hi * 100, 2) + " percent."
    });

    for (i = 0; i <= 4; i++) {
      var gy = PLOT_Y + PLOT_H * i / 4;
      svg.appendChild(svgEl("line", {
        "class": "grid", x1: PLOT_X, y1: gy, x2: PLOT_X + PLOT_W, y2: gy
      }));
      var tick = svgEl("text", {
        "class": "tick", x: PLOT_X - 8, y: gy + 3, "text-anchor": "end"
      });
      tick.textContent = fixed(yHi - (yHi - yLo) * i / 4, 2);
      svg.appendChild(tick);

      var gx = PLOT_X + PLOT_W * i / 4;
      var xtick = svgEl("text", {
        "class": "tick", x: gx, y: PLOT_Y + PLOT_H + 16, "text-anchor": "middle"
      });
      xtick.textContent = fixed((lo + (hi - lo) * i / 4) * 100, 2) + "%";
      svg.appendChild(xtick);
    }

    svg.appendChild(svgEl("line", {
      "class": "axis", x1: PLOT_X, y1: PLOT_Y, x2: PLOT_X, y2: PLOT_Y + PLOT_H
    }));
    svg.appendChild(svgEl("line", {
      "class": "axis", x1: PLOT_X, y1: PLOT_Y + PLOT_H, x2: PLOT_X + PLOT_W, y2: PLOT_Y + PLOT_H
    }));

    var pts = [];
    for (i = 0; i < CURVE_POINTS; i++) {
      pts.push(sx(ys[i]).toFixed(2) + "," + sy(ps[i]).toFixed(2));
    }
    svg.appendChild(svgEl("polyline", { "class": "curve", points: pts.join(" ") }));
    svg.appendChild(svgEl("circle", {
      "class": "marker", cx: sx(centre).toFixed(2), cy: sy(ins.cleanPrice).toFixed(2), r: 3.5
    }));

    var label = svgEl("text", {
      "class": "tick", x: PLOT_X + PLOT_W / 2, y: SVG_H - 6, "text-anchor": "middle"
    });
    label.textContent = "yield";
    svg.appendChild(label);
    return svg;
  }

  function cell(row, text, cls) {
    var td = document.createElement("td");
    td.textContent = text;
    if (cls) {
      td.className = cls;
    }
    row.appendChild(td);
    return td;
  }

  function scheduleTable(ins) {
    var growth = 1 + ins.yieldToMaturity / ins.periodsPerYear;
    var adjust = 1;
    if (ins.stub === "SIMPLE" && ins.flows.length) {
      var rate = ins.yieldToMaturity / ins.periodsPerYear;
      var first = ins.flows[0][2];
      adjust = Math.pow(1 + rate, first) / (1 + rate * first);
    }
    var box = document.createElement("div");
    box.className = "tw sched";

    var tbl = document.createElement("table");
    var head = tbl.createTHead().insertRow();
    var titles = ["Payment", "Amount", "Periods", "Discount factor", "Present value"];
    for (var h = 0; h < titles.length; h++) {
      var th = document.createElement("th");
      th.textContent = titles[h];
      th.setAttribute("data-k", h === 0 ? "s" : "n");
      if (h === 0) {
        th.className = "left";
      }
      head.appendChild(th);
    }

    var body = tbl.createTBody();
    var total = 0;
    for (var k = 0; k < ins.flows.length; k++) {
      var flow = ins.flows[k];
      var discount = Math.pow(growth, -flow[2]) * adjust;
      var present = flow[1] * discount;
      total += present;
      var row = body.insertRow();
      cell(row, flow[0], "id");
      cell(row, fixed(flow[1], 10));
      cell(row, fixed(flow[2], 10));
      cell(row, fixed(discount, 12));
      cell(row, fixed(present, 10));
    }

    var foot = tbl.createTFoot().insertRow();
    cell(foot, "Sum", "id");
    cell(foot, "");
    cell(foot, "");
    cell(foot, "");
    cell(foot, fixed(total, 6));
    var check = tbl.createTFoot().insertRow();
    cell(check, "Dirty price to face", "id");
    cell(check, "");
    cell(check, "");
    cell(check, "");
    cell(check, fixed(ins.dirtyPrice * ins.faceValue / 100, 6));

    box.appendChild(tbl);
    wireSort(tbl);
    return box;
  }

  function metric(label, value, cls) {
    var box = document.createElement("div");
    box.className = "metric";
    var name = document.createElement("span");
    name.textContent = label;
    var val = document.createElement("b");
    val.textContent = value;
    if (cls) {
      val.className = cls;
    }
    box.appendChild(name);
    box.appendChild(val);
    return box;
  }

  var panel = document.createElement("section");
  panel.className = "detail";
  panel.setAttribute("aria-live", "polite");
  wrap.parentNode.insertBefore(panel, wrap.nextSibling);

  function describe(ins) {
    var bits = [];
    if (ins.couponRate !== undefined) {
      bits.push(fixed(ins.couponRate * 100, 3) + "%");
    }
    if (ins.frequency) {
      bits.push(ins.frequency.toLowerCase().replace(/_/g, "-"));
    }
    if (ins.dayCount) {
      bits.push(ins.dayCount);
    }
    if (ins.stub && ins.flows && ins.flows.length) {
      var n1 = ins.flows[0][2];
      if (Math.abs(n1 - Math.round(n1)) > 1e-9) {
        bits.push(ins.stub === "SIMPLE"
          ? "simple first period" : "compounded first period");
      }
    }
    if (ins.businessDayConvention && ins.businessDayConvention !== "NONE") {
      bits.push(ins.businessDayConvention.toLowerCase().replace(/_/g, " "));
    }
    if (ins.endOfMonth) {
      bits.push("end of month");
    }
    if (ins.maturityDate) {
      bits.push("matures " + ins.maturityDate);
    }
    return bits.join(" · ");
  }

  function render(index) {
    var ins = list[index];
    panel.textContent = "";

    var heading = document.createElement("h3");
    heading.textContent = ins.id;
    panel.appendChild(heading);

    var conv = document.createElement("p");
    conv.className = "conv";
    conv.textContent = describe(ins);
    panel.appendChild(conv);

    var metrics = document.createElement("div");
    metrics.className = "metrics";
    metrics.appendChild(metric("Clean", fixed(ins.cleanPrice, 10)));
    metrics.appendChild(metric("Accrued", fixed(ins.accruedInterest, 10)));
    metrics.appendChild(metric("Dirty", fixed(ins.dirtyPrice, 10)));
    metrics.appendChild(metric("YTM", fixed(ins.yieldToMaturity, 10)));
    metrics.appendChild(metric("Mac. dur.", fixed(ins.macaulayDuration, 10)));
    metrics.appendChild(metric("Mod. dur.", fixed(ins.modifiedDuration, 10)));
    metrics.appendChild(metric("DV01", fixed(ins.dv01, 10)));
    metrics.appendChild(metric("Convexity", fixed(ins.convexity, 10)));
    metrics.appendChild(metric("WAL (yr)", fixed(ins.weightedAverageLife, 10)));

    var cur = curve[ins.id];
    if (cur) {
      metrics.appendChild(metric("Curve clean", fixed(cur.curveCleanPrice, 10)));
      metrics.appendChild(metric("Basis", signed(cur.basisPer100, 10),
        signClass(cur.basisPer100)));
      metrics.appendChild(metric("Spread bp", signed(cur.spreadBasisPoints, 10),
        signClass(cur.spreadBasisPoints)));
    }
    panel.appendChild(metrics);

    if (ins.flows && ins.flows.length) {
      var figure = document.createElement("figure");
      figure.appendChild(chart(ins));
      var caption = document.createElement("figcaption");
      caption.textContent = "Clean price against yield over "
        + MINUS + "300 to +300 basis points, summed in this page from the "
        + ins.flows.length + " cash flows the engine emitted. The marker is the quoted yield.";
      figure.appendChild(caption);
      panel.appendChild(figure);

      var schedHeading = document.createElement("h4");
      schedHeading.textContent = "Cash flow schedule";
      panel.appendChild(schedHeading);
      var schedNote = document.createElement("p");
      schedNote.className = "note";
      schedNote.textContent = "Amounts are in face currency, not per 100. Periods is the "
        + "discount exponent the engine computed, which already carries the day count, the "
        + "roll and any odd period. The two footer rows are the check: the present values sum "
        + "to the dirty price scaled to this instrument's face value of "
        + fixed(ins.faceValue, 2) + ". They are shown to six decimals, not ten, because this "
        + "page re-derives each present value from ten-decimal text rather than from the "
        + "engine's own doubles, which costs up to about 5e-8 of a unit."
        + (ins.stub === "SIMPLE"
          ? " The discount factors shown already carry the Appendix B simple-interest "
            + "adjustment to the fractional first period, so the column sums with no further "
            + "scaling." : "");
      panel.appendChild(schedNote);
      panel.appendChild(scheduleTable(ins));
    } else {
      var note = document.createElement("p");
      note.className = "note";
      note.textContent = "Cash flows for this instrument are outside the inline budget of "
        + data.flowBudgetBytes + " bytes, so no curve is drawn here. The full schedule is in "
        + "valuations.json.";
      panel.appendChild(note);
    }
  }

  var selected = -1;

  function select(index, focus) {
    if (index < 0 || index >= list.length) {
      return;
    }
    selected = index;
    for (var i = 0; i < rows.length; i++) {
      if (i === index) {
        rows[i].className = "sel";
        rows[i].setAttribute("aria-selected", "true");
      } else {
        rows[i].className = "";
        rows[i].setAttribute("aria-selected", "false");
      }
    }
    render(index);
    if (focus) {
      rows[index].focus();
    }
    if (window.history && window.history.replaceState) {
      window.history.replaceState(null, "", "#" + encodeURIComponent(list[index].id));
    }
  }

  function visible() {
    var out = [];
    for (var i = 0; i < rows.length; i++) {
      if (!rows[i].hidden) {
        out.push(i);
      }
    }
    return out;
  }

  function step(delta) {
    var shown = visible();
    var at = shown.indexOf(selected);
    var next = at < 0 ? 0 : at + delta;
    if (next >= 0 && next < shown.length) {
      select(shown[next], true);
    }
  }

  for (var r = 0; r < rows.length; r++) {
    (function (index) {
      var row = rows[index];
      row.tabIndex = 0;
      row.setAttribute("aria-selected", "false");
      row.addEventListener("click", function () {
        select(index, false);
      });
      row.addEventListener("keydown", function (event) {
        if (event.key === "Enter" || event.key === " ") {
          event.preventDefault();
          select(index, false);
        } else if (event.key === "ArrowDown") {
          event.preventDefault();
          step(1);
        } else if (event.key === "ArrowUp") {
          event.preventDefault();
          step(-1);
        }
      });
    }(r));
  }

  function numeric(text) {
    return parseFloat(text.replace(/−/g, "-").replace(/[%,]/g, ""));
  }

  function wireSort(target) {
    var head = target.tHead;
    if (!head || !target.tBodies.length) {
      return;
    }
    var headers = [].slice.call(head.rows[0].cells);
    var body = target.tBodies[0];
    var order = {};
    for (var h = 0; h < headers.length; h++) {
      (function (column, th) {
        var kind = th.getAttribute("data-k");
        if (!kind) {
          return;
        }
        th.addEventListener("click", function () {
          var asc = order[column] !== "asc";
          order = {};
          order[column] = asc ? "asc" : "desc";
          for (var k = 0; k < headers.length; k++) {
            headers[k].removeAttribute("aria-sort");
          }
          th.setAttribute("aria-sort", asc ? "ascending" : "descending");

          var items = [].slice.call(body.rows);
          items.sort(function (a, b) {
            var x = a.cells[column].textContent;
            var y = b.cells[column].textContent;
            var cmp = kind === "n"
              ? numeric(x) - numeric(y)
              : x < y ? -1 : x > y ? 1 : 0;
            return asc ? cmp : -cmp;
          });
          for (var m = 0; m < items.length; m++) {
            body.appendChild(items[m]);
          }
        });
      }(h, headers[h]));
    }
  }

  var tables = document.querySelectorAll("table");
  for (var t = 0; t < tables.length; t++) {
    wireSort(tables[t]);
  }

  var bar = document.createElement("div");
  bar.className = "bar";
  var filter = document.createElement("input");
  filter.type = "search";
  filter.placeholder = "Filter instruments";
  filter.setAttribute("aria-label", "Filter instruments by identifier");
  var hint = document.createElement("span");
  hint.className = "hint";
  bar.appendChild(filter);
  bar.appendChild(hint);
  wrap.parentNode.insertBefore(bar, wrap);

  function updateHint(shown) {
    hint.textContent = shown === rows.length
      ? rows.length + " instruments · click a row, or sort by any column"
      : shown + " of " + rows.length + " instruments";
  }

  filter.addEventListener("input", function () {
    var needle = filter.value.toLowerCase();
    var shown = 0;
    for (var i = 0; i < rows.length; i++) {
      var match = list[i].id.toLowerCase().indexOf(needle) >= 0;
      rows[i].hidden = !match;
      if (match) {
        shown++;
      }
    }
    updateHint(shown);
    if (shown && rows[selected] && rows[selected].hidden) {
      select(visible()[0], false);
    }
  });

  document.body.className = document.body.className
    ? document.body.className + " js" : "js";
  if (rows.length > 25) {
    wrap.className = wrap.className + " tall";
  }
  var statics = document.getElementById("static-charts");
  if (statics) {
    statics.hidden = true;
  }
  updateHint(rows.length);

  var wanted = 0;
  if (window.location.hash.length > 1) {
    var target = decodeURIComponent(window.location.hash.slice(1));
    for (var w = 0; w < list.length; w++) {
      if (list[w].id === target) {
        wanted = w;
        break;
      }
    }
  }
  select(wanted, false);
}());
