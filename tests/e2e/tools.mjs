// What both end-to-end tests need: the two programs, their output and a link that can be cut.
import { spawn } from "node:child_process";
import net from "node:net";
import path from "node:path";
import { fileURLToPath } from "node:url";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../..");
export const receiverExe = path.join(root, "windows/PocketMic.Cli/bin/Release/net10.0-windows10.0.19041.0/duovaaz-cli.exe");
export const senderLib = path.join(root, "android/sender-cli/build/install/sender-cli/lib/*");
export const java = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, "bin/java") : "java";
export const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

export function run(command, args, env = {}) {
  const child = spawn(command, args, { env: { ...process.env, ...env } });
  const lines = [];
  let rest = "";
  const take = (chunk) => {
    const parts = (rest + chunk).split(/\r?\n/);
    rest = parts.pop();
    for (const text of parts) lines.push({ time: Date.now(), text });
  };
  child.stdout.on("data", take);
  child.stderr.on("data", take);
  const exited = new Promise((r) => child.on("exit", r).on("error", (e) => { lines.push({ time: Date.now(), text: String(e) }); r(-1); }));
  return { child, lines, exited };
}

/** @param since only lines after this moment count */
export async function waitFor(process, pattern, ms = 20000, since = 0) {
  for (const end = Date.now() + ms; Date.now() < end; await sleep(50)) {
    const hit = process.lines.find((l) => l.time >= since && pattern.test(l.text));
    if (hit) return hit;
  }
  throw new Error(`No line matched ${pattern}:\n${process.lines.map((l) => l.text).join("\n")}`);
}

/** A TCP relay that can be cut, to imitate Wi-Fi dropping out. */
export function relay(from, to) {
  let sockets = [], up = true;
  const server = net.createServer((a) => {
    if (!up) return a.destroy();
    const b = net.connect(to, "127.0.0.1");
    for (const s of [a, b]) { s.setNoDelay(true); s.on("error", () => {}); s.on("close", () => { a.destroy(); b.destroy(); }); }
    a.pipe(b); b.pipe(a);
    sockets.push(a, b);
  }).listen(from, "127.0.0.1");
  return { cut() { up = false; sockets.forEach((s) => s.destroy()); sockets = []; }, restore() { up = true; }, close() { this.cut(); server.close(); } };
}

export const check = (ok, message) => { if (!ok) throw new Error(message); };
