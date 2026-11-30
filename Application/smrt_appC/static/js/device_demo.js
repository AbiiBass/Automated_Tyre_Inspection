/* ==========================================================================
   "Choose Your Device" tutorial animation (technician home page).

   A port of DemoDeviceToApp() from the SMRT Technician Android app
   (TutorialOverlay.kt): same 284 x 150 drawing, same colours, same 5.6 s loop.

     one hand holds the ESP32 gauge, the other holds the phone running the app.
     The thumb presses the gauge's button, a message travels over the internet
     and the tyre box in the app fills in with the reading.

   Timeline (p = 0..1 across the 5.6 s loop):
     0.18-0.24  thumb presses the button         0.30-0.36  thumb lets go
     0.22-0.44  ripple around the button         0.24-0.95  gauge LCD shows 1.18
     0.32-0.66  gold message flies over the cloud
     0.66-0.95  tyre box on the phone shows 1.18 mm, green

   tutorial.js calls window.TutorialDemos.device(container) whenever a step that
   contains <div data-demo="device"> is shown. The loop ends by itself when the
   container leaves the page or stays hidden (tour closed). With "reduce motion"
   switched on in the system, one still frame (reading received) is drawn instead.
   ========================================================================== */
(function () {
  'use strict';

  var NS = 'http://www.w3.org/2000/svg';
  var LOOP_MS = 5600;

  // Same palette as the Android theme
  var RED = [0xC8, 0x10, 0x2E], RED_DARK = [0x9C, 0x0C, 0x24];
  var INK = '#14100D', GOLD = '#A9772C', GOLD_DEEP = '#7C591C';
  var HAIRLINE = '#E7E1D6', GREY = '#5B5348', SUCCESS = '#2E7D4F';
  var SKIN = '#F1C6A1', SKIN_DARK = '#DDA67C';

  function ramp(p, a, b) { return Math.min(1, Math.max(0, (p - a) / (b - a))); }
  function mix(c1, c2, t) {
    return 'rgb(' + [0, 1, 2].map(function (i) { return Math.round(c1[i] + (c2[i] - c1[i]) * t); }).join(',') + ')';
  }

  function add(parent, tag, attrs, text) {
    var node = document.createElementNS(NS, tag);
    for (var k in attrs) node.setAttribute(k, attrs[k]);
    if (text !== undefined) node.textContent = text;
    parent.appendChild(node);
    return node;
  }
  function rect(parent, x, y, w, h, r, fill, extra) {
    var a = { x: x, y: y, width: w, height: h, fill: fill };
    if (r) { a.rx = r; a.ry = r; }
    for (var k in (extra || {})) a[k] = extra[k];
    return add(parent, 'rect', a);
  }
  function circle(parent, cx, cy, r, fill, extra) {
    var a = { cx: cx, cy: cy, r: r, fill: fill };
    for (var k in (extra || {})) a[k] = extra[k];
    return add(parent, 'circle', a);
  }
  function line(parent, x1, y1, x2, y2, width, stroke) {
    return add(parent, 'line', {
      x1: x1, y1: y1, x2: x2, y2: y2, stroke: stroke, 'stroke-width': width, 'stroke-linecap': 'round',
    });
  }
  // Text centred on (cx, cy), like Android's label()
  function label(parent, text, cx, cy, size, fill, weight) {
    return add(parent, 'text', {
      x: cx, y: cy, dy: '0.35em', 'text-anchor': 'middle',
      'font-size': size, 'font-weight': weight || 700, fill: fill,
    }, text);
  }

  // The message's flight path (quadratic curve from the gauge, over the cloud, to the phone)
  var A = { x: 100, y: 42 }, C = { x: 142, y: -8 }, B = { x: 186, y: 42 };
  function at(k) {
    var m = 1 - k;
    return {
      x: m * m * A.x + 2 * m * k * C.x + k * k * B.x,
      y: m * m * A.y + 2 * m * k * C.y + k * k * B.y,
    };
  }

  var REST = { x: 48, y: 104 }, DOWN = { x: 63, y: 93 };   // thumb tip: resting / pressing the button

  function build(host) {
    host.innerHTML = '';
    var svg = add(host, 'svg', {
      viewBox: '0 0 284 150', preserveAspectRatio: 'xMidYMid meet', 'aria-hidden': 'true',
      'font-family': "Roboto, 'Segoe UI', system-ui, -apple-system, Helvetica, Arial, sans-serif",   // Android draws this in Roboto
    });
    var r = {};

    rect(svg, 0, 0, 284, 150, 0, '#F1EDE4');

    // ---- left hand + ESP32 gauge --------------------------------------------------------
    rect(svg, 38, 98, 56, 38, 16, SKIN);                      // palm
    rect(svg, 44, 120, 42, 40, 12, SKIN);                     // forearm
    rect(svg, 36, 26, 58, 86, 11, INK);                       // body
    rect(svg, 36, 62, 58, 4, 2, GOLD);                        // stripe
    rect(svg, 43, 33, 44, 22, 4, '#B8E6C9');                  // LCD
    r.lcd = label(svg, '--.--', 65, 44, 13, '#6E8F7B');
    label(svg, 'ESP32', 65, 74, 8, '#B9B1A3');
    r.buttonRim = circle(svg, 65, 92, 11, '#5C0A17');
    r.button = circle(svg, 65, 92, 9, mix(RED, RED_DARK, 0));
    r.ripple = circle(svg, 65, 92, 10, 'none', { stroke: GOLD, 'stroke-width': 2.5, opacity: 0 });
    [86, 98, 110].forEach(function (y) { line(svg, 104, y, 88, y, 10, SKIN); });     // fingers round the edge
    r.thumbDark = line(svg, 34, 118, REST.x, REST.y, 13, SKIN_DARK);                 // thumb that presses
    r.thumb = line(svg, 34, 118, REST.x, REST.y, 11, SKIN);

    // ---- right hand + phone ----------------------------------------------------------------
    rect(svg, 206, 100, 46, 56, 12, SKIN);                    // forearm / palm
    rect(svg, 190, 6, 64, 114, 11, INK);                      // phone body
    rect(svg, 194, 13, 56, 100, 6, '#FFFFFF');                // screen
    rect(svg, 194, 13, 56, 9, 0, INK);
    rect(svg, 194, 22, 56, 2, 0, '#C8102E');
    rect(svg, 199, 30, 26, 4, 2, HAIRLINE);                   // label line
    r.boxFill = rect(svg, 199, 38, 46, 22, 5, '#FFFCF5');     // tyre box
    r.boxBorder = rect(svg, 199, 38, 46, 22, 5, 'none', { 'stroke-width': 1.6, stroke: GOLD });
    r.boxText = label(svg, '...', 222, 49, 12, GOLD_DEEP);
    r.boxUnit = label(svg, 'mm', 238, 49, 7, GREY, 400);
    r.status = rect(svg, 199, 65, 30, 3.5, 2, GOLD);          // status line under the box
    rect(svg, 199, 76, 46, 4, 2, HAIRLINE);
    rect(svg, 199, 84, 36, 4, 2, HAIRLINE);
    rect(svg, 199, 97, 46, 11, 4, '#C8102E');                 // "Complete" button
    [78, 90, 102].forEach(function (y) { line(svg, 176, y, 194, y, 10, SKIN); });    // fingers round the left edge
    line(svg, 262, 112, 251, 92, 13, SKIN_DARK);              // thumb on the right edge
    line(svg, 262, 112, 251, 92, 11, SKIN);

    // ---- the message travelling through the internet -------------------------------------
    for (var i = 1; i <= 9; i++) {                            // faint dotted route
      var q = at(i / 10);
      circle(svg, q.x, q.y, 1.6, 'rgba(0,0,0,0.2)');
    }
    var cloud = '#D9D2C3';
    circle(svg, 133, 17, 7, cloud);
    circle(svg, 142, 12, 9, cloud);
    circle(svg, 151, 17, 7, cloud);
    rect(svg, 133, 15, 18, 9, 4, cloud);
    label(svg, 'internet', 142, 30, 7, GREY, 600);
    r.trail = [4, 3, 2, 1].map(function (n) { return { n: n, node: circle(svg, 0, 0, 4.2, GOLD, { opacity: 0 }) }; });
    r.dot = circle(svg, 0, 0, 6, GOLD, { opacity: 0 });
    r.dotCore = circle(svg, 0, 0, 2.4, '#FFFFFF', { opacity: 0 });
    return r;
  }

  function place(node, pt, opacity) {
    node.setAttribute('cx', pt.x);
    node.setAttribute('cy', pt.y);
    node.setAttribute('opacity', opacity);
  }

  function render(r, p) {
    var press = ramp(p, 0.18, 0.24) - ramp(p, 0.30, 0.36);      // 0 -> 1 -> 0 (thumb pressing)
    var travel = ramp(p, 0.32, 0.66);                           // message flight 0 -> 1
    var flying = p >= 0.32 && p <= 0.66;
    var received = p > 0.66 && p <= 0.95;
    var lcdOn = p >= 0.24 && p <= 0.95;

    // gauge LCD
    r.lcd.textContent = lcdOn ? '1.18' : '--.--';
    r.lcd.setAttribute('fill', lcdOn ? INK : '#6E8F7B');

    // button + ripple
    var br = 9 * (1 - 0.18 * press);
    r.buttonRim.setAttribute('r', br + 2);
    r.button.setAttribute('r', br);
    r.button.setAttribute('fill', mix(RED, RED_DARK, press));
    if (p >= 0.22 && p <= 0.44) {
      var k = ramp(p, 0.22, 0.44);
      r.ripple.setAttribute('r', 10 + 30 * k);
      r.ripple.setAttribute('opacity', 0.55 * (1 - k));
    } else {
      r.ripple.setAttribute('opacity', 0);
    }

    // thumb
    var tx = REST.x + (DOWN.x - REST.x) * press;
    var ty = REST.y + (DOWN.y - REST.y) * press;
    [r.thumbDark, r.thumb].forEach(function (l) { l.setAttribute('x2', tx); l.setAttribute('y2', ty); });

    // tyre box on the phone
    r.boxFill.setAttribute('fill', received ? '#F4FAF6' : '#FFFCF5');
    r.boxBorder.setAttribute('stroke', received ? SUCCESS : GOLD);
    r.boxBorder.setAttribute('stroke-opacity', received ? 1 : (Math.floor(p * 10) % 2 === 0 ? 1 : 0.45));   // blinks while listening
    r.boxText.textContent = received ? '1.18' : '...';
    r.boxText.setAttribute('x', received ? 218 : 222);          // leave room for the "mm"
    r.boxText.setAttribute('fill', received ? SUCCESS : GOLD_DEEP);
    r.boxUnit.setAttribute('opacity', received ? 1 : 0);
    r.status.setAttribute('width', received ? 38 : 30);
    r.status.setAttribute('fill', received ? SUCCESS : GOLD);

    // message in flight
    if (flying) {
      r.trail.forEach(function (t) {
        place(t.node, at(Math.max(travel - t.n * 0.035, 0)), 0.5 - t.n * 0.1);
      });
      var q = at(travel);
      place(r.dot, q, 1);
      place(r.dotCore, q, 1);
    } else {
      r.trail.forEach(function (t) { t.node.setAttribute('opacity', 0); });
      r.dot.setAttribute('opacity', 0);
      r.dotCore.setAttribute('opacity', 0);
    }
  }

  function start(host) {
    var refs = build(host);
    render(refs, 0);

    var reduced = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    if (reduced) { render(refs, 0.8); return; }          // one still frame: the reading has arrived

    var t0 = performance.now();
    (function frame(now) {
      if (!host.isConnected) return;                      // next step replaced it
      if (host.offsetParent !== null) {
        render(refs, ((now - t0) % LOOP_MS) / LOOP_MS);
      } else if (now - t0 > 1500) {
        return;                                           // stayed hidden: the tour was closed
      }
      requestAnimationFrame(frame);
    })(t0);
  }

  window.TutorialDemos = window.TutorialDemos || {};
  window.TutorialDemos.device = start;
  window.TutorialDemos._deviceRender = function (host, p) {   // for tests / screenshots: draw one frame
    var refs = build(host);
    render(refs, p);
    return refs;
  };
})();
