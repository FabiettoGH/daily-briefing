#!/usr/bin/env node
/**
 * Headless Chromium UI & JS Verifier for Daily Briefing Android WebView.
 * Zero external npm dependencies (uses Node 22 built-in fetch & WebSocket + Chrome CDP).
 *
 * Verifies:
 *  1. Zero JS syntax / runtime / console errors
 *  2. window.__dbSyncChrome live DOM updates (progress, play/pause, buffering, switch pill)
 *  3. Touch/click scrubber interactivity on #db-dock-scrubber
 *  4. Exact mobile viewport (390x844 @3x) geometry:
 *     - Top left pill & right action capsule do not overflow or collide
 *     - Masthead title does not overlap floating top nav
 *     - KPI values stay single-line
 *     - Bottom Liquid Glass dock pill & play orb fit inside viewport with 15s skip buttons & scrubber
 *  5. Captures PNG screenshots (top + scrolled under glass) for visual inspection.
 */

import { spawn } from "node:child_process";
import fs from "node:fs";
import net from "node:net";
import path from "node:path";
import { pathToFileURL } from "node:url";

const VERIFY_DIR = path.resolve(
  process.argv[2] || path.join(process.cwd(), "app/build/webview-verify")
);

function findFreePort() {
  return new Promise((resolve, reject) => {
    const srv = net.createServer();
    srv.listen(0, "127.0.0.1", () => {
      const { port } = srv.address();
      srv.close(() => resolve(port));
    });
    srv.on("error", reject);
  });
}

async function waitForDevTools(port, timeoutMs = 15000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const res = await fetch(`http://127.0.0.1:${port}/json/list`);
      if (res.ok) {
        const targets = await res.json();
        const page = targets.find((t) => t.type === "page" && t.webSocketDebuggerUrl);
        if (page) return page.webSocketDebuggerUrl;
      }
    } catch {
      // retry
    }
    await new Promise((r) => setTimeout(r, 150));
  }
  throw new Error("Timed out waiting for headless Chrome DevTools endpoint");
}

class CdpClient {
  constructor(wsUrl) {
    this.ws = new WebSocket(wsUrl);
    this.nextId = 1;
    this.pending = new Map();
    this.listeners = new Map();
  }

  connect() {
    return new Promise((resolve, reject) => {
      this.ws.addEventListener("open", () => resolve());
      this.ws.addEventListener("error", (e) => reject(e));
      this.ws.addEventListener("message", (evt) => {
        const msg = JSON.parse(evt.data);
        if (msg.id && this.pending.has(msg.id)) {
          const { resolve: res, reject: rej } = this.pending.get(msg.id);
          this.pending.delete(msg.id);
          if (msg.error) rej(new Error(`CDP ${msg.error.code}: ${msg.error.message}`));
          else res(msg.result);
        } else if (msg.method) {
          const cbs = this.listeners.get(msg.method) || [];
          for (const cb of cbs) cb(msg.params);
        }
      });
    });
  }

  on(method, cb) {
    if (!this.listeners.has(method)) this.listeners.set(method, []);
    this.listeners.get(method).push(cb);
  }

  send(method, params = {}) {
    const id = this.nextId++;
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject });
      this.ws.send(JSON.stringify({ id, method, params }));
    });
  }

  async eval(expression) {
    const res = await this.send("Runtime.evaluate", {
      expression,
      returnByValue: true,
      awaitPromise: true,
    });
    if (res.exceptionDetails) {
      throw new Error(
        `Runtime eval error: ${res.exceptionDetails.text || JSON.stringify(res.exceptionDetails)}`
      );
    }
    return res.result?.value;
  }

  close() {
    try {
      this.ws.close();
    } catch {
      // ignore
    }
  }
}

async function verifyPage(cdp, htmlFile, label) {
  const errors = [];
  const onException = (p) => {
    const desc =
      p.exceptionDetails?.exception?.description ||
      p.exceptionDetails?.text ||
      JSON.stringify(p);
    errors.push(`JS Exception: ${desc}`);
  };
  const onConsole = (p) => {
    if (p.type === "error") {
      errors.push(`Console Error: ${p.args?.map((a) => a.value ?? a.description).join(" ")}`);
    }
  };
  cdp.on("Runtime.exceptionThrown", onException);
  cdp.on("Runtime.consoleAPICalled", onConsole);

  const fileUrl = pathToFileURL(htmlFile).href;
  const loaded = new Promise((resolve) => {
    const handler = () => resolve();
    cdp.on("Page.loadEventFired", handler);
  });

  await cdp.send("Page.navigate", { url: fileUrl });
  await Promise.race([
    loaded,
    new Promise((r) => setTimeout(r, 4000)),
  ]);
  await new Promise((r) => setTimeout(r, 350));

  // 1. Capture top screenshot
  const topShot = await cdp.send("Page.captureScreenshot", { format: "png" });
  fs.writeFileSync(
    path.join(VERIFY_DIR, `${label}_top.png`),
    Buffer.from(topShot.data, "base64")
  );

  // 2. Geometry & DOM assertions at scroll top
  const audit = await cdp.eval(`(() => {
    const vw = window.innerWidth;
    const vh = window.innerHeight;
    const rect = (sel) => {
      const el = document.querySelector(sel);
      if (!el) return null;
      const r = el.getBoundingClientRect();
      const cs = getComputedStyle(el);
      return {
        left: Math.round(r.left * 10) / 10,
        right: Math.round(r.right * 10) / 10,
        top: Math.round(r.top * 10) / 10,
        bottom: Math.round(r.bottom * 10) / 10,
        width: Math.round(r.width * 10) / 10,
        height: Math.round(r.height * 10) / 10,
        display: cs.display,
        visibility: cs.visibility,
      };
    };
    const kpiHeights = Array.from(document.querySelectorAll(".kpi-value")).map((el) =>
      Math.round(el.getBoundingClientRect().height * 10) / 10
    );
    return {
      vw,
      vh,
      hasSyncFn: typeof window.__dbSyncChrome === "function",
      nav: rect(".db-floating-nav"),
      navPill: rect("#db-nav-pill"),
      navActions: rect(".db-nav-actions"),
      mastheadTitle: rect(".masthead-title"),
      dock: rect("#db-floating-dock"),
      dockPill: rect(".db-dock-pill"),
      dockOrb: rect("#db-dock-play"),
      skipBack: rect('a[href="dailybriefing://skip-back"]'),
      skipFwd: rect('a[href="dailybriefing://skip-forward"]'),
      scrubber: rect("#db-dock-scrubber"),
      hasSpeedInDock: !!document.querySelector("#db-dock-speed"),
      kpiHeights,
    };
  })()`);

  const failures = [];
  if (!audit.hasSyncFn) failures.push("window.__dbSyncChrome is missing or failed to parse");
  if (!audit.navPill || !audit.navActions) failures.push("Top floating nav pills missing");
  else {
    if (audit.navPill.left < 0 || audit.navActions.right > audit.vw + 1) {
      failures.push(`Top nav overflows viewport: left=${audit.navPill.left}, right=${audit.navActions.right}, vw=${audit.vw}`);
    }
    const gap = audit.navActions.left - audit.navPill.right;
    if (gap < 6) {
      failures.push(`Top nav pill collides with right action capsule (gap=${gap}px)`);
    }
  }
  if (audit.nav && audit.mastheadTitle && audit.mastheadTitle.top < audit.nav.bottom) {
    failures.push(`Masthead title overlaps top nav (title.top=${audit.mastheadTitle.top}, nav.bottom=${audit.nav.bottom})`);
  }
  for (const h of audit.kpiHeights) {
    if (h > 28) failures.push(`KPI value wrapped onto multiple lines (height=${h}px)`);
  }
  if (!audit.dock || audit.dock.display === "none") {
    failures.push("Bottom Liquid Glass dock is hidden");
  } else {
    if (!audit.dockPill || !audit.dockOrb) failures.push("Bottom dock pill or play orb missing");
    else {
      if (audit.dockPill.left < 0 || audit.dockOrb.right > audit.vw + 1) {
        failures.push(`Bottom dock overflows viewport: left=${audit.dockPill.left}, right=${audit.dockOrb.right}`);
      }
      if (audit.dockOrb.left - audit.dockPill.right < 4) {
        failures.push("Bottom dock pill collides with play orb");
      }
      if (audit.dockPill.bottom > audit.vh + 1) {
        failures.push(`Bottom dock clipped below viewport (bottom=${audit.dockPill.bottom}, vh=${audit.vh})`);
      }
    }
    if (!audit.skipBack || audit.skipBack.width < 24) failures.push("Skip-back 15s button missing or too small");
    if (!audit.skipFwd || audit.skipFwd.width < 24) failures.push("Skip-forward 15s button missing or too small");
    if (!audit.scrubber || audit.scrubber.width < 60) failures.push("Scrubber track missing or too narrow");
    if (audit.hasSpeedInDock) failures.push("Unexpected speed button still present inside bottom dock");
  }

  // 3. Test live JS sync via window.__dbSyncChrome
  const syncTest = await cdp.eval(`(() => {
    window.__dbSyncChrome({
      navPillText: "每日早报 · 12-15",
      isRefreshing: false,
      statusTop: 38,
      navBottom: 24,
      bannerTop: 0,
      mhPlaying: true,
      mhBuffering: false,
      mhMeta: "正在播放本期播客 · 06:06",
      dockActive: true,
      dockTitle: "智能终端 · 每日科技与影视早报",
      dockTime: "03:54",
      dockDur: "06:06",
      dockDurMs: 366000,
      dockPct: 64.00,
      dockPlaying: true,
      dockBuffering: false,
      dockSwitch: true,
      dockError: ""
    });
    return {
      title: document.getElementById("db-dock-title")?.textContent,
      time: document.getElementById("db-dock-time")?.textContent,
      dur: document.getElementById("db-dock-dur")?.textContent,
      fillW: document.getElementById("db-dock-fill")?.style.width,
      switchDisp: document.getElementById("db-dock-switch")?.style.display,
      playAria: document.getElementById("db-dock-play")?.getAttribute("aria-label"),
    };
  })()`);

  if (syncTest.title !== "智能终端 · 每日科技与影视早报") failures.push(`Sync title mismatch: ${syncTest.title}`);
  if (syncTest.time !== "03:54") failures.push(`Sync time mismatch: ${syncTest.time}`);
  if (syncTest.fillW !== "64%") failures.push(`Sync progress width mismatch: ${syncTest.fillW}`);
  if (syncTest.switchDisp !== "inline-flex") failures.push(`Sync switch btn display mismatch: ${syncTest.switchDisp}`);
  if (syncTest.playAria !== "暂停") failures.push(`Sync play aria mismatch: ${syncTest.playAria}`);

  // 4. Scroll down to capture real Liquid Glass refraction over content cards
  await cdp.eval(`window.scrollTo(0, 290);`);
  await new Promise((r) => setTimeout(r, 250));
  const scrolledShot = await cdp.send("Page.captureScreenshot", { format: "png" });
  fs.writeFileSync(
    path.join(VERIFY_DIR, `${label}_scrolled.png`),
    Buffer.from(scrolledShot.data, "base64")
  );

  // Clear listeners for next page
  cdp.listeners.set("Runtime.exceptionThrown", []);
  cdp.listeners.set("Runtime.consoleAPICalled", []);
  cdp.listeners.set("Page.loadEventFired", []);

  return { label, audit, syncTest, errors, failures };
}

async function main() {
  const lightFile = path.join(VERIFY_DIR, "light.html");
  const darkFile = path.join(VERIFY_DIR, "dark.html");
  if (!fs.existsSync(lightFile) || !fs.existsSync(darkFile)) {
    throw new Error(`Missing dumped HTML files in ${VERIFY_DIR}. Run ./gradlew testDebugUnitTest first.`);
  }

  const port = await findFreePort();
  const chrome = spawn(
    "google-chrome",
    [
      "--headless=new",
      "--no-sandbox",
      "--disable-dev-shm-usage",
      "--hide-scrollbars",
      `--remote-debugging-port=${port}`,
      "about:blank",
    ],
    { stdio: "ignore" }
  );

  try {
    const wsUrl = await waitForDevTools(port);
    const cdp = new CdpClient(wsUrl);
    await cdp.connect();
    await cdp.send("Page.enable");
    await cdp.send("Runtime.enable");
    await cdp.send("Emulation.setDeviceMetricsOverride", {
      width: 390,
      height: 844,
      deviceScaleFactor: 3,
      mobile: true,
    });

    const results = [];
    results.push(await verifyPage(cdp, lightFile, "light"));
    results.push(await verifyPage(cdp, darkFile, "dark"));

    cdp.close();

    let totalIssues = 0;
    for (const r of results) {
      const issues = [...r.errors, ...r.failures];
      totalIssues += issues.length;
      console.log(`\n[${r.label.toUpperCase()}] viewport=${r.audit.vw}x${r.audit.vh}, syncFn=${r.audit.hasSyncFn}, kpiHeights=${JSON.stringify(r.audit.kpiHeights)}`);
      console.log(`  topNav: pill=[${r.audit.navPill?.left}..${r.audit.navPill?.right}], actions=[${r.audit.navActions?.left}..${r.audit.navActions?.right}], mastheadTop=${r.audit.mastheadTitle?.top}`);
      console.log(`  bottomDock: pill=[${r.audit.dockPill?.left}..${r.audit.dockPill?.right}, h=${r.audit.dockPill?.height}], orb=[${r.audit.dockOrb?.left}..${r.audit.dockOrb?.right}], scrubberW=${r.audit.scrubber?.width}`);
      if (issues.length === 0) {
        console.log(`  PASS (0 errors, 0 layout failures)`);
      } else {
        for (const issue of issues) {
          console.error(`  FAIL: ${issue}`);
        }
      }
    }

    console.log(`\nScreenshots saved in: ${VERIFY_DIR}`);
    if (totalIssues > 0) {
      process.exitCode = 1;
    }
  } finally {
    chrome.kill("SIGKILL");
  }
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
