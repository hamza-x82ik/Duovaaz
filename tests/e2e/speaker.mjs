// End-to-end test of Speaker mode: the real Windows sharing code sends a synthetic tone over TCP
// and TLS to the real phone-side code. Only the playback device of the laptop (TestTone) and the
// loudspeaker of the phone (MeasuringSpeaker) are replaced. No sound of the computer is recorded.
// The delays are those of the software on one computer. They are not a measurement of a phone.
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { checkDelays, checkMute, checkNothingHeard, checkRecovery, checkStream } from "./checks.mjs";
import { check, java, receiverExe, relay, run, senderLib, sleep, waitFor } from "./tools.mjs";

const seconds = Number(process.env.E2E_SECONDS ?? 30);
const only = new RegExp(process.env.E2E_ONLY ?? "");  // for the long run, see speaker-long.yml
const MAX_DELAY_MS = 300;                          // a guard against mistakes, not a promise

/** One laptop and one phone that are already paired. The scenario plays both users. */
async function scenario(name, port, { drift = 0, link = false, play }) {
  if (!only.test(name)) return true;
  const data = mkdtempSync(path.join(tmpdir(), "duovaaz-speaker-"));
  const laptop = run(receiverExe, ["run", "--test-sink", "--test-tone", "--port", String(port), "--pair"], { POCKETMIC_DATA: data });
  let phone, proxy;
  const rows = () => phone.lines.filter((l) => l.text.startsWith("STATS ")).map((l) => JSON.parse(l.text.slice(6)));
  try {
    let uri = (await waitFor(laptop, /^TEST-PAIR /)).text.slice(10);
    if (link) { proxy = relay(port + 1000, port); uri = uri.replace(`p=${port}`, `p=${port + 1000}`); }
    phone = run(java, ["-cp", senderLib, "MainKt", "speaker", uri, "--host", "127.0.0.1", "--drift", String(drift)]);
    await waitFor(phone, /^EVENT ready/, 30000);
    /**
     * The program confirms each command with the time at which it was done. The other program can be faster than
     * this confirmation. So whoever waits for an effect looks for it from before the command.
     */
    const tell = async (who, command) => {
      const since = Date.now();
      who.child.stdin.write(command + "\n");
      const done = await waitFor(who, new RegExp(`^(DID|EVENT) ${command} \\d+$`), 5000, since);
      return Number(done.text.split(" ").at(-1));
    };
    const captures = () => laptop.lines.filter((l) => l.text.startsWith("CAPTURE open")).map((l) => l.text.slice(13));
    const shares = () => laptop.lines.filter((l) => l.text.startsWith("SHARE ")).map((l) => ({ time: l.time, ...JSON.parse(l.text.slice(6)) }));
    const phase = (word, since = 0, ms = 20000) => waitFor(laptop, new RegExp(`^SHARE \\{"phase":"${word}"`), ms, since);
    const playing = async (since = 0, ms = 20000) => {
      const { text } = await waitFor(phone, /^STATE PLAYING muted=false/, ms, since);
      await phase("Sharing", since);               // the laptop says it only after the phone has confirmed it
      return Number(text.split(" ").at(-1));
    };
    /** The usual beginning. Nothing may be captured before the laptop's user has agreed. */
    const ask = async () => {
      await tell(phone, "ask");
      await phase("Asked");
      await sleep(700);
      check(captures().length === 0, "the laptop captured sound before anybody agreed");
      await tell(laptop, "approve a");
      return playing();
    };
    const summary = await play({ drift, laptop, phone, proxy, tell, captures, shares, phase, playing, ask, rows });
    console.log(`PASS  ${name}: ${summary}`);
    return true;
  } catch (e) {
    console.log(`FAIL  ${name}: ${e.message}`);
    if (phone) for (const { blocks, ...row } of rows()) console.log(`      ${JSON.stringify(row)} tone ${blocks.map((b) => b.toneDb).join(" ")} purity ${Math.min(...blocks.map((b) => b.purity))}`);
    for (const p of [laptop, phone]) for (const l of p?.lines.filter((x) => !/^STATS|^SHARE|[\u2580-\u259f]/.test(x.text)).slice(-40) ?? []) console.log(`      ${l.time} ${l.text}`);
    return false;
  } finally {
    phone?.child.kill();
    laptop.child.kill();
    proxy?.close();
    await laptop.exited;
    rmSync(data, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 });
  }
}

const describe = (m) => `${m.seconds} s judged, ${m.badMs} ms disturbed, ${m.underflows} underflows, ${m.missingAtStart} frames lost at the start, `
  + `buffer ${m.last.depthMs} of ${m.last.targetMs} ms, correction now ${m.last.ppm} and at most ${m.maxPpm} ppm`;
const middle = (values) => values[Math.floor(values.length / 2)];

/** Asks, listens, stops, and checks that Stop works at once. */
const listen = async ({ drift, phone, tell, ask, rows, laptop, shares }) => {
  const live = await ask();
  await sleep(seconds * 1000);
  const end = Date.now();
  const stopped = await tell(phone, "stop");
  await waitFor(laptop, /^CAPTURE close a/, 2000, end);
  await sleep(2500);
  const measured = rows();
  const result = checkStream(measured, { live, end, seconds, rate: 48000, drift });
  // A block lasts 50 ms, so the first one that began after Stop is judged.
  checkNothingHeard(measured, { from: stopped + 50, to: stopped + 1200, what: "after Stop" });
  const during = shares().filter((s) => s.phase === "Sharing" && s.time > live + 3000 && s.time < end);
  const [first, last] = [during[0], during.at(-1)], n = last.Numbers;
  // Five moments of the whole time, so that growth can be told from the first fill-up.
  const over = (key) => [0, 1, 2, 3, 4].map((i) => during[Math.round((during.length - 1) * i / 4)][key]).join(", ");
  const cpu = (last.cpuMs - first.cpuMs) / (last.time - first.time) * 100;
  check(n.Dropped === 0, `the laptop dropped ${n.Dropped} frames`);
  return `${describe(result)}. Laptop: source open after ${n.CaptureOpenMs.toFixed(0)} ms, first frame ${n.FirstFrameMs.toFixed(0)} ms, `
    + `phone plays ${n.FirstPlayingMs.toFixed(0)} ms after the approval, CPU ${cpu.toFixed(1)} % of one core with the test tools, `
    + `memory ${over("memoryMb")} MB, managed ${over("heapMb")} MB, handles ${over("handles")}. Phone program: ${measured[3].memoryMb} to ${measured.at(-5).memoryMb} MB`;
};

const first = [
  scenario("speaker: the phone asks, 48 kHz stereo", 18775, { play: listen }),
  scenario("speaker: the phone's clock is 300 ppm faster", 18776, { drift: 300, play: listen }),
  scenario("speaker: mute and unmute", 18777, {
    play: async ({ phone, tell, ask, rows, captures }) => {
      const live = await ask();
      await sleep(8000);
      const mute = await tell(phone, "mute");
      await sleep(8000);
      const unmute = await tell(phone, "unmute");
      await sleep(10000);
      const end = Date.now();
      await sleep(1500);
      const result = checkMute(rows(), { live, mute, unmute, end, rate: 48000 });
      check(captures().length === 1, "mute on the phone must not stop the sharing");
      return `silent while muted, afterwards ${describe(result)}`;
    },
  }),
  scenario("speaker: 10 second link loss, with a mute in between", 18778, {
    link: true,
    play: async ({ phone, laptop, proxy, tell, ask, rows, phase, playing, captures }) => {
      await ask();
      await sleep(4000);
      const cut = Date.now();
      proxy.cut();
      await waitFor(laptop, /^CAPTURE close a/, 3000, cut);
      await phase("Reconnecting", cut);
      await tell(phone, "mute");
      await sleep(10000);
      proxy.restore();
      const restored = Date.now();
      await waitFor(phone, /^STATE PLAYING muted=true/, 15000, restored);
      await sleep(3000);
      const before = Date.now();
      const unmute = await tell(phone, "unmute");
      const back = await playing(before, 15000);
      await sleep(8000);
      const end = Date.now();
      await sleep(1500);
      const measured = rows();
      checkNothingHeard(measured, { from: cut + 500, to: unmute, what: "from the loss to the unmute" });
      check(captures().join() === "a,a", `the laptop captured ${captures().join()}`);
      return `silent for ${((unmute - cut) / 1000).toFixed(1)} s, then ${describe(checkRecovery(measured, { back, end, rate: 48000 }))}`;
    },
  }),
];
const results = await Promise.all(first);
results.push(...await Promise.all([
  scenario("speaker: the phone's clock is 300 ppm slower", 18785, { drift: -300, play: listen }),
  scenario("speaker: the laptop invites, then its source is unplugged", 18786, {
    play: async ({ laptop, phone, tell, phase, playing, rows, captures }) => {
      await waitFor(laptop, /^SHARE /);
      await tell(laptop, "invite a");
      await waitFor(phone, /^STATE INVITED/);
      await sleep(700);
      check(captures().length === 0, "the laptop captured sound before the phone accepted");
      await tell(phone, "accept");
      const live = await playing();
      await sleep(7000);
      const end = Date.now();
      const unplugged = await tell(laptop, "unplug a");
      await phase("NeedsSource", end);
      await waitFor(phone, /^STATE NO_SOURCE/, 5000, end);
      await sleep(3000);
      check(captures().join() === "a", "the laptop chose another source by itself");
      const before = Date.now();
      const approved = await tell(laptop, "approve b");
      const back = await playing(before);
      await sleep(7000);
      const over = Date.now();
      const stopped = await tell(laptop, "stop");
      await sleep(2500);
      const measured = rows();
      checkRecovery(measured, { back: live, end, rate: 48000 });
      checkNothingHeard(measured, { from: unplugged + 500, to: approved, what: "without a source" });
      const result = checkRecovery(measured, { back, end: over, rate: 48000 });
      checkNothingHeard(measured, { from: stopped + 300, to: stopped + 1200, what: "after Stop on the laptop" });
      return `waited for a new approval, then ${describe(result)}`;
    },
  }),
  scenario("speaker: delay of the software", 18787, {
    play: async ({ laptop, phone, tell, ask, rows }) => {
      await ask();
      await sleep(3000);
      const since = await tell(laptop, "pulses 20");
      await sleep(22000);
      const times = (p, word) => p.lines.filter((l) => l.time >= since && l.text.startsWith(word)).map((l) => Number(l.text.split(" ")[1]));
      const delays = checkDelays(times(laptop, "PULSE "), times(phone, "HEARD "), { maxMs: MAX_DELAY_MS });
      const bufferMs = rows().at(-1).depthMs;
      check(bufferMs <= 90, `the pauses between the pulses have filled the phone's buffer to ${bufferMs} ms`);
      return `${delays.length} pulses from the test source to the test loudspeaker: middle ${middle(delays)} ms, from ${delays[0]} to ${delays.at(-1)} ms. `
        + `40 ms of it are the pretend loudspeaker, ${bufferMs} ms the buffer of the phone`;
    },
  }),
]));
process.exit(results.every(Boolean) ? 0 : 1);
