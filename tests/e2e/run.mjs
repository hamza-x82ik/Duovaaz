// End-to-end test: the real Windows receiver and the real phone-side code talk
// over TCP and TLS. Only the microphone (synthetic tone) and the sound card
// (measuring test sink) are replaced. Scenarios run in parallel.
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { checkMute, checkRecovery, checkStream } from "./checks.mjs";
import { check, java, receiverExe, relay, run, senderLib, sleep, waitFor } from "./tools.mjs";

const seconds = Number(process.env.E2E_SECONDS ?? 30);

async function scenario(name, port, { rate = 48000, extra = [], link = false, during = async () => {}, verify }) {
  const data = mkdtempSync(path.join(tmpdir(), "pocketmic-e2e-"));
  const startReceiver = (...more) => run(receiverExe, ["run", "--test-sink", "--port", String(port), ...more], { POCKETMIC_DATA: data });
  let receiver = startReceiver("--pair");
  const restartReceiver = async (pauseMs) => {
    receiver.child.kill();
    await receiver.exited;
    await sleep(pauseMs);
    receiver = startReceiver();                   // a new process that only has the saved files
    return Date.now();
  };
  let sender, proxy, rows = [];
  try {
    let uri = (await waitFor(receiver, /^TEST-PAIR /)).text.slice(10);
    if (link) { proxy = relay(port + 1000, port); uri = uri.replace(`p=${port}`, `p=${port + 1000}`); }
    sender = run(java, ["-cp", senderLib, "MainKt", uri, String(seconds), String(rate), "--host", "127.0.0.1", ...extra]);
    const live = (await waitFor(sender, /STATE Live/)).time;
    const events = await during(proxy, restartReceiver) ?? {};
    const code = await sender.exited;
    await sleep(1500);                            // the receiver reports the last second when it is complete
    rows = receiver.lines.filter((l) => l.text.startsWith("STATS ")).map((l) => JSON.parse(l.text.slice(6)));
    check(code === 0, `sender exit ${code}: ${sender.lines.map((l) => l.text).join(" | ")}`);
    for (const { text } of sender.lines) {
      const event = /^EVENT (\w+) (\d+)$/.exec(text);
      if (event) events[event[1]] = Number(event[2]);
    }
    check(events.end, "the phone program did not report its end");
    const summary = verify({ rows, events: { live, seconds, rate, ...events }, sender });
    console.log(`PASS  ${name}: ${summary}\n      ${timing(rows, sender)}`);
    return true;
  } catch (e) {
    console.log(`FAIL  ${name}: ${e.message}\n      ${sender ? timing(rows, sender) : ""}`);
    for (const { blocks, ...row } of rows) console.log(`      ${JSON.stringify(row)} tone ${blocks.map((b) => b.toneDb).join(" ")} purity ${Math.min(...blocks.map((b) => b.purity))}`);
    return false;
  } finally {
    sender?.child.kill();
    receiver.child.kill();
    proxy?.close();
    await receiver.exited;
    rmSync(data, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 });
  }
}

/** How punctual the test programs were. Only information: it never excuses a bad signal. */
function timing(rows, sender) {
  const sent = sender.lines.find((l) => l.text.startsWith("SENT "))?.text ?? "no SENT line";
  return `sink late by ms ${rows.map((r) => r.lateMs).join(" ")} | ${sent}`;
}

const describe = (m) => `${m.seconds} s judged, ${m.badMs} ms disturbed, ${m.underflows} underflows, ${m.missingAtStart} frames lost at the start, `
  + `buffer ${m.last.depthMs} ms, correction at most ${m.maxPpm} ppm, round trip ${m.last.rttMs} ms`;

const results = await Promise.all([
  scenario("48 kHz stream", 18765, { verify: ({ rows, events }) => describe(checkStream(rows, events)) }),
  scenario("44.1 kHz stream", 18766, { rate: 44100, verify: ({ rows, events }) => describe(checkStream(rows, events)) }),
  scenario("16 kHz stream (Bluetooth quality)", 18767, { rate: 16000, verify: ({ rows, events }) => describe(checkStream(rows, events)) }),
  scenario("mute and unmute", 18768, {
    // Counted from the start of the program. On a busy machine it took up to 3.6 s until the connection stood.
    extra: ["--mute-at", "11", "--unmute-at", "19"],
    verify: ({ rows, events, sender }) => {
      const result = checkMute(rows, events);
      // The rows prove that the laptop knew it. The phone has to say it at the right time too.
      const said = (text, from, to) => sender.lines.some((l) => text.test(l.text) && l.time >= from - 50 && l.time <= to);
      check(said(/^STATE Muted/, events.mute, events.unmute), "the phone did not report the mute");
      check(said(/^STATE Live/, events.unmute, events.end), "the phone did not report the unmute");
      return `silent while muted, afterwards ${describe(result)}`;
    },
  }),
  scenario("receiver restarts, pairing is remembered", 18770, {
    during: async (_, restart) => {
      await sleep(8000);
      return { restarted: await restart(3000) };
    },
    verify: ({ rows, events, sender }) => {
      const back = sender.lines.find((l) => l.time > events.restarted && /STATE Live/.test(l.text));
      check(back, `no recovery: ${sender.lines.map((l) => l.text).join(" | ")}`);
      const after = checkRecovery(rows, { back: back.time, end: events.end, rate: events.rate });
      return `live again ${((back.time - events.restarted) / 1000).toFixed(1)} s after the restart, without pairing. Then ${describe(after)}`;
    },
  }),
  scenario("10 second link loss", 18769, {
    link: true,
    during: async (proxy) => {
      await sleep(5000);
      const cut = Date.now();
      proxy.cut();
      await sleep(10000);
      proxy.restore();
      return { cut, restored: Date.now() };
    },
    verify: ({ rows, events, sender }) => {
      check(sender.lines.some((l) => /STATE Reconnecting/.test(l.text)), "the phone did not report reconnecting");
      const back = sender.lines.find((l) => l.time > events.restored && /STATE Live/.test(l.text));
      check(back, "no recovery");
      const recovery = (back.time - events.restored) / 1000;
      check(recovery < 15, `recovery took ${recovery} s`);
      const after = checkRecovery(rows, { back: back.time, end: events.end, rate: events.rate });
      return `recovered ${recovery.toFixed(1)} s after the link returned. Then ${describe(after)}`;
    },
  }),
]);
process.exit(results.every(Boolean) ? 0 : 1);
