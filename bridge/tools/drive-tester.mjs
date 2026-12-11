// mtg-ar bridge test helper. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
// Drives the deck tester page (bridge/web/tester.html) in headless Chrome like a person, step by step:
//   1. paste a deck list with a typo, Check deck, click the "did you mean" fix, Confirm deck
//   2. two opponents: a precon picked by name, and "random precon with colors" (red)
//   3. 2 short games, Run   4. results, then Play again, then Edit deck (the list is still there)
// Screenshots: <outDir>/tester-step1.png ... tester-step6.png
//   node drive-tester.mjs <chrome debug port> <page url> <outDir>
import { writeFileSync } from "node:fs";

const [port, url, outDir] = process.argv.slice(2);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// --- tiny DevTools Protocol client (same as drive-window.mjs)
const targets = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json();
const ws = new WebSocket(targets.find((t) => t.type === "page").webSocketDebuggerUrl);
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
async function waitFor(expr, seconds, what) {
  for (let i = 0; i < seconds * 4; i++) {
    if (await js(expr)) return;
    await sleep(250);
  }
  throw new Error("timed out waiting for " + what);
}
let shot = 0;
async function screenshot(what) {
  const r = await cdp("Page.captureScreenshot", { format: "png", captureBeyondViewport: true });
  const file = `${outDir}/tester-step${++shot}.png`;
  writeFileSync(file, Buffer.from(r.result.data, "base64"));
  console.log(`screenshot ${file}: ${what}`);
}
function check(ok, what) {
  console.log((ok ? "ok    " : "FAIL  ") + what);
  if (!ok) { ws.close(); process.exit(1); }
}
// click a button whose text contains label (inside an optional CSS scope)
const click = (label, scope = "body") => js(`(() => {
  const b = [...document.querySelector(${JSON.stringify(scope)}).querySelectorAll("button")].find(b => b.textContent.includes(${JSON.stringify(label)}) && !b.disabled && b.offsetParent);
  if (b) b.click();
  return !!b;
})()`);

await cdp("Emulation.setDeviceMetricsOverride", { width: 1300, height: 900, deviceScaleFactor: 1, mobile: false });
await cdp("Page.navigate", { url });
await waitFor(`!!document.getElementById("setup") && !document.getElementById("setup").hidden`, 120, "the page");

// ---- step 1: paste a list with a typo
await js(`(async () => {
  const r = await (await fetch('/api/deckfile?name=example-mutant-menace.txt')).json();
  const ta = document.querySelector('#myEditor .list');
  ta.value = r.text.replace('Agent Frank Horrigan', 'Agent Frank Horigan');
  ta.dispatchEvent(new Event('input'));
  document.getElementById('deckName').value = 'My Mutants';
})()`);
check(await click("Check deck", "#myEditor"), "pressed Check deck");
await waitFor(`!!document.querySelector('#myEditor button.sug')`, 30, "a did-you-mean button");
const flagged = await js(`document.querySelector('#myEditor .bad').innerText`);
check(flagged.includes("Agent Frank Horigan") && flagged.includes("Agent Frank Horrigan?"), "typo flagged inline: " + flagged.replace(/\n/g, " "));
check(await js(`document.getElementById('confirm').disabled`), "Confirm is off while a name is wrong");
await screenshot("typo flagged with did-you-mean");
await click("Agent Frank Horrigan?", "#myEditor .lines");
await waitFor(`document.querySelector('#myEditor .count').innerText.includes('all cards recognized')`, 30, "the fixed list to check out");
check((await js(`document.querySelector('#myEditor .list').value`)).includes("1 Agent Frank Horrigan (PIP)"), "the line was fixed in the paste box");
check((await js(`document.querySelector('#myEditor .cmd').value`)) === "The Wise Mothman", "commander shown: The Wise Mothman");
check(await click("Confirm deck"), "pressed Confirm deck");
await waitFor(`!document.getElementById('step2').hidden && document.querySelectorAll('.col').length === 1`, 10, "step 2");
check((await js(`document.getElementById('lockedText').innerText`)).includes("100 cards"), "deck locked in: 100 cards");

// ---- step 2: two opponents, different modes
const precon = await js(`data.precons.map(p => p.name).find(n => n.startsWith('The Fantastic Four'))`);
await js(`(() => {
  const col = document.querySelectorAll('.col')[0];
  col.querySelector('input[value=precon]').click();
  const inp = col.querySelector('.preconName'); inp.value = ${JSON.stringify(precon)}; inp.dispatchEvent(new Event('input'));
})()`);
check(await click("+ Add player"), "pressed + Add player");
await js(`(() => {
  const col = document.querySelectorAll('.col')[1];
  const kind = col.querySelector('.kind'); kind.value = 'colors'; kind.dispatchEvent(new Event('change'));
  col.querySelector('.colors button[data-c=R]').click();
})()`);
check((await js(`document.getElementById('playerCount').innerText`)).startsWith("3 players"), "3 players: you + 2 opponent columns");
check((await js(`document.querySelectorAll('.col')[0].querySelector('.precon .hint').innerText`)).includes("found"), "precon found by name: " + precon);
await screenshot("two opponent columns");

// ---- step 3: 2 short games
await js(`(() => { document.querySelector('details').open = true;
  document.getElementById('games').value = 2; document.getElementById('maxRounds').value = 5; })()`);
check(await js(`['earlyEnd','concede','quiet'].every(id => document.getElementById(id).checked) && +document.getElementById('aiThinkSeconds').value === 2`),
  "speed-ups (early end, concede, batch mode, AI 2 s per decision) are on by default");
check(await click("Run", "#step3"), "pressed Run");
await waitFor(`!document.getElementById('progress').hidden`, 10, "the progress bar");
await screenshot("running");

// ---- step 4: results
await waitFor(`!!document.getElementById('summary') && !document.getElementById('results').hidden`, 600, "the results");
const summary = await js(`document.getElementById('summary').innerText`);
check(/My Mutants: won \d+ of 2 games/.test(summary), "results: " + summary);
const manaRows = await js(`document.querySelector('#mana + p + table').querySelectorAll('tr').length`);
check(manaRows === 9, "card counter table: 8 turns");
check(/\d+ games ended early .*\d+ times a player conceded/.test(await js(`document.getElementById('early').innerText`)), "early-end and concede counts shown");
const opponents = await js(`[...document.querySelectorAll('#resultBody table')[1].querySelectorAll('tr')].slice(1).map(r => r.cells[0].innerText)`);
check(opponents.some(o => o.startsWith('The Fantastic Four')), "head-to-head lists " + opponents.join(", "));
const firstReport = await js(`document.getElementById('reportLink').innerText`);
await screenshot("results");

// ---- Play again: same setup, a new run
check(await click("Play again"), "pressed Play again");
await waitFor(`!document.getElementById('progress').hidden`, 10, "the second run");
await waitFor(`!document.getElementById('results').hidden && document.getElementById('reportLink').innerText !== ${JSON.stringify(firstReport)}`, 600, "the second results");
check(/My Mutants: won \d+ of 2 games/.test(await js(`document.getElementById('summary').innerText`)), "second run results shown");
await screenshot("results after Play again");

// ---- Edit deck: back to step 1 with everything kept
check(await click("Edit deck"), "pressed Edit deck");
await waitFor(`!document.getElementById('setup').hidden`, 5, "step 1 again");
check((await js(`document.querySelector('#myEditor .list').value`)).includes("Agent Frank Horrigan") && !(await js(`document.querySelector('#myEditor .list').readOnly`)),
  "the list is still there and editable");
check((await js(`document.querySelectorAll('.col').length`)) === 2, "both opponent columns kept");
await screenshot("edit deck");
ws.close();
console.log("TESTER PAGE FLOW OK");
