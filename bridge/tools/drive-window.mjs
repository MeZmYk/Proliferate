// mtg-ar bridge test helper. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
// Drives the desktop test window (bridge/web/window.html) in headless Chrome by CLICKING ITS BUTTONS,
// to prove the page works without a person. Uses the Chrome DevTools Protocol over Node's built-in WebSocket.
//
//   node drive-window.mjs <chrome debug port> <page url> <plan.json> <screenshot.png> <end-screenshot.png>
//
// plan.json = list of steps tried in order, e.g. [{"click":"Play Forest"}, {"number":3},
//   {"amounts":{"Raging Goblin":1,"Opponent":2}}, {"click":"Grizzly Bears"}, {"click":"Submit"},
//   {"screenshot":true}]. A step is used when the open decision has a matching button; otherwise a
// simple default is clicked (Pass, Keep, Auto, OK, Submit, ...). Stops at GAME OVER.
import { readFileSync, writeFileSync } from "node:fs";

const [port, url, planFile, shotFile, endShotFile] = process.argv.slice(2);
const plan = JSON.parse(readFileSync(planFile, "utf8"));
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// --- tiny DevTools Protocol client
const targets = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json();
const page = targets.find((t) => t.type === "page");
const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise((r) => (ws.onopen = r));
let nextId = 1;
const waiting = new Map();
ws.onmessage = (e) => {
  const m = JSON.parse(e.data);
  if (m.id && waiting.has(m.id)) { waiting.get(m.id)(m); waiting.delete(m.id); }
};
function cdp(method, params = {}) {
  const id = nextId++;
  ws.send(JSON.stringify({ id, method, params }));
  return new Promise((r) => waiting.set(id, r));
}
async function js(expr) {
  const r = await cdp("Runtime.evaluate", { expression: expr, returnByValue: true, awaitPromise: true });
  if (r.result.exceptionDetails) throw new Error(JSON.stringify(r.result.exceptionDetails));
  return r.result.result.value;
}
async function screenshot(file) {
  const r = await cdp("Page.captureScreenshot", { format: "png", captureBeyondViewport: true });
  writeFileSync(file, Buffer.from(r.result.data, "base64"));
  console.log("screenshot saved: " + file);
}

await cdp("Emulation.setDeviceMetricsOverride", { width: 1500, height: 1000, deviceScaleFactor: 1, mobile: false });
await cdp("Page.navigate", { url });

// --- read the page and click like a person would
const look = `(() => {
  const body = document.getElementById("dbody");
  const buttons = [...body.querySelectorAll("button")].map(b => ({ label: b.textContent, disabled: b.disabled }));
  return { status: document.getElementById("status").textContent, text: body.innerText.split("\\n")[0],
           buttons, inputs: body.querySelectorAll("input").length };
})()`;
const click = (label, exact) => js(`(() => {
  const b = [...document.querySelectorAll("#dbody button")].find(b => ${exact ? "b.textContent === " + JSON.stringify(label)
      : "b.textContent.includes(" + JSON.stringify(label) + ")"} && !b.disabled);
  if (b) b.click();
  return !!b;
})()`);

let step = 0, clicks = 0, lastText = "", same = 0, errors = 0;
const kinds = new Set();
for (let i = 0; i < 4000; i++) {
  await sleep(150);
  const v = await js(look);
  if (v.status.startsWith("GAME OVER")) { console.log(v.status); break; }
  if (!v.buttons.length || v.text.startsWith("Waiting")) continue;
  const kind = (v.text.match(/^\[(\w+)/) || [])[1];
  kinds.add(kind);
  const sig = v.text + "|" + v.buttons.map(b => b.label).join(",");
  same = sig === lastText ? same + 1 : 0;   // the same decision again (still on screen)
  lastText = sig;
  if (v.text && (await js(`!!document.querySelector("#dbody .error")`))) {
    errors++;
    if (errors > 20) { console.log("FAILED: the bridge keeps refusing our answers: " + sig); break; }
  }
  if (same > 0 && same < 4) continue;       // give the bridge a moment to answer

  const s = plan[step];
  if (s && s.screenshot) { await screenshot(shotFile); step++; continue; }
  if (s && s.click && v.buttons.some(b => b.label.includes(s.click))) {
    // an exact label wins ("Opponent" the player, not "Hill Giant (Opponent, #150)")
    if (!(await click(s.click, true))) await click(s.click, false);
    step++; clicks++; console.log(`[${kind}] clicked "${s.click}"`); continue;
  }
  if (s && s.number !== undefined && kind === "number") {
    await js(`document.querySelector("#dbody input").value = ${s.number}`);
    await click("OK", true); step++; clicks++; console.log(`[number] typed ${s.number} + OK`); continue;
  }
  if (s && s.amounts && v.text.includes("[" + (s.kind || kind) + "]") && v.inputs > 0) {
    // type each amount into the input next to the option whose label contains the key
    await js(`(() => { const want = ${JSON.stringify(s.amounts)};
      for (const line of document.querySelectorAll("#dbody div")) {
        const input = line.querySelector("input"); if (!input) continue;
        input.value = 0;
        for (const [k, n] of Object.entries(want)) if (line.textContent.includes(k)) input.value = n;
      } })()`);
    await click("Submit split", true); step++; clicks++; console.log(`[${kind}] typed split ${JSON.stringify(s.amounts)} + Submit split`); continue;
  }
  // --- defaults (only buttons that can be clicked right now)
  const labels = v.buttons.filter(b => !b.disabled).map(b => b.label);
  let pick = null;
  if (kind === "priority") pick = labels.find(l => l === "Pass");
  else if (kind === "number" && v.inputs) pick = "OK";
  else if (v.inputs && labels.includes("Auto")) pick = "Auto";
  else if (v.inputs && labels.includes("Submit split")) pick = "Submit split";
  else pick = ["Keep", "Auto", "OK", "Submit", "Pass", "Play"].find(l => labels.includes(l));
  // multi-select whose Submit is still disabled: pick the next option not picked yet ("1. ..." = picked)
  if (!pick) pick = labels.find(l => l !== "Concede" && !/^\d+\. /.test(l));
  if (!pick) continue;
  await click(pick, true); clicks++;
}
await sleep(500);
await screenshot(endShotFile);
// The server keeps running: press "New game" and check that a new game's first decision shows up.
let rematch = false;
for (let i = 0; i < 50 && !rematch; i++) {
  await sleep(200);
  if (i === 5) await click("New game", true);
  const v = await js(look);
  rematch = i > 5 && v.text.startsWith("[");
}
console.log("new game after GAME OVER: " + (rematch ? "ok" : "FAILED"));
console.log(`clicks=${clicks} planStepsUsed=${step}/${plan.length} decisionKindsSeen=${[...kinds].join(",")}`);
process.exit(step === plan.length && errors <= 20 && rematch ? 0 : 2);
