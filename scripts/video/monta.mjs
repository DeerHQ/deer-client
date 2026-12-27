// Monta il video del README: registrazione del giro guidato, didascalie, movimenti e musica.
//   node scripts/video/monta.mjs <giro> <uscita.mp4> [secondi da provare, separati da virgole]
// <giro> contiene frames/ e shots/ del tema scuro, e light/ con gli screenshot chiari.
// Servono Chrome (o CHROME con il suo percorso) e ffmpeg. Con i secondi scrive solo quei fotogrammi, in PNG.
import { spawn, spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const tour = resolve(process.argv[2]), target = resolve(process.argv[3]);
const samples = process.argv[4]?.split(",").map(Number);
const FPS = 30, LENGTH = 86, OUTRO = 80, WORKERS = 6;
const CHROME = process.env.CHROME || "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome";
const url = (...path) => pathToFileURL(join(tour, ...path)).href;

const captions = readFileSync(join(tour, "frames", "timeline.tsv"), "utf8").trim().split("\n").map((l) => l.split("\t"));
const start = (prefix) => {
  const found = captions.find(([, text]) => text.startsWith(prefix));
  if (!found) throw new Error("didascalia non trovata: " + prefix);
  return Number(found[0]) / 1000;
};
// at: quando entra (sulle misure, ogni 2 secondi). from/to: secondi dopo l'inizio della parte registrata, mostrati in play.
const SCENES = [
  { at: 4, part: "Start page", from: 1, to: 3.6, title: "Pick up where you left off", line: "Recent connections, scripts and favourite queries on one page" },
  { at: 8, part: "Connect in one", from: 1.2, to: 9.2, play: 5.8, camera: [[0, .5, .5, 1], [1, .42, .2, 1.75]],
    title: "Write SQL that knows your schema", line: "Tables, columns and joins complete as you type" },
  { at: 14, part: "Run it", from: 0, to: 3.4, camera: [[0, .42, .2, 1.75], [.7, .5, .5, 1]],
    title: "Run it", line: "Every column shows its type, every run its time" },
  { at: 18, part: "A chart", from: 0, to: 3.8, camera: [[0, .5, .5, 1], [1.2, .85, .55, 1.55]],
    title: "Turn a result into a chart", line: "Right beside the rows it comes from" },
  { at: 22, part: "Mistakes", from: .4, to: 4.4, camera: [[0, .42, .15, 1.8]],
    title: "Catch mistakes before you run", line: "Unknown tables and columns are underlined as you type" },
  { at: 26, part: "An AI chat", from: .2, to: 6.6, camera: [[0, .5, .5, 1], [.9, .85, .8, 1.6], [2.5, .85, .4, 1.6]],
    title: "Ask in plain words", line: "The AI writes the SQL. Its answer waits for you." },
  { at: 34, part: "The answer goes", from: 0, to: 4.6, camera: [[0, .85, .4, 1.6], [.6, .42, .25, 1.5], [3.2, .5, .5, 1]],
    title: "You decide what runs", line: "The query lands in the editor. It never runs by itself." },
  { at: 40, part: "Fix with AI", from: .2, to: 10, camera: [[0, .42, .2, 1.5], [1.4, .5, .45, 1.15], [4.2, .42, .2, 1.6]],
    title: "Fix a query with AI", line: "See the change first, then accept it" },
  { at: 48, part: "Table data", from: .3, to: 9, play: 7.6, camera: [[0, .5, .5, 1], [5.2, .8, .4, 1.4]],
    title: "Explore data without writing a query", line: "Filter from a cell, group rows, colour what matters" },
  { at: 56, part: "References", from: .6, to: 4.5, camera: [[0, .5, .5, 1], [2.2, .8, .45, 1.4]],
    title: "Follow the relationships", line: "See every row that points to this one" },
  { at: 60, part: "ER diagrams", from: .5, to: 4.5, camera: [[0, .6, .5, 1.12], [1.2, .62, .52, 1.3]],
    title: "See the whole schema", line: "ER diagrams with notes and a layout you can save" },
  { at: 64, part: "Visual query", from: .3, to: 3.9, camera: [[0, .5, .5, 1], [1.5, .7, .55, 1.15]],
    title: "Build queries visually", line: "Joins come from the keys, and the SQL is always there" },
  { at: 68, part: "Production", from: .3, to: 3.9, camera: [[0, .5, .5, 1], [1.2, .4, .15, 1.6]],
    title: "Know when you are in production", line: "A red stripe and a PROD chip, everywhere" },
  { at: 72, part: "Dashboards", from: .5, to: 4.3, camera: [[0, .5, .5, 1], [1.2, .5, .34, 1.22]],
    title: "Keep an eye on the numbers", line: "Dashboards built from your own queries" },
  { at: 76, shots: [url("light", "grid.png"), url("shots", "grid.png")],
    title: "Light or dark", line: "Easy on the eyes at any hour" },
];
const scenes = SCENES.map((s, i) => {
  const length = (SCENES[i + 1]?.at ?? OUTRO) - s.at;
  return s.part ? { ...s, from: start(s.part) + s.from, to: start(s.part) + s.to, play: s.play ?? length } : s;
});
const frames = readdirSync(join(tour, "frames")).filter((f) => f.endsWith(".jpg")).sort()
  .map((f) => [Number(f.slice(1, -4)), url("frames", f)]);
const data = { scenes, frames, outro: OUTRO, length: LENGTH };

/** Chrome senza finestra, comandato dai suoi canali 3 e 4: nessuna porta aperta e nessuna dipendenza. */
async function browser(profile) {
  const child = spawn(CHROME, ["--headless=new", "--remote-debugging-pipe", `--user-data-dir=${profile}`, "--no-first-run",
    "--hide-scrollbars", "--allow-file-access-from-files", "--force-color-profile=srgb", "about:blank"],
  { stdio: ["ignore", "ignore", "ignore", "pipe", "pipe"] });
  const waiting = new Map();
  let id = 0, rest = "";
  child.stdio[4].on("data", (chunk) => {
    const parts = (rest + chunk).split("\0");
    rest = parts.pop();
    for (const part of parts) {
      const message = JSON.parse(part), done = waiting.get(message.id);
      waiting.delete(message.id);
      if (done) message.error ? done[1](new Error(message.error.message)) : done[0](message.result);
    }
  });
  const send = (method, params = {}, sessionId) => new Promise((ok, fail) => {
    waiting.set(++id, [ok, fail]);
    child.stdio[3].write(JSON.stringify({ id, method, params, sessionId }) + "\0");
  });
  const { targetId } = await send("Target.createTarget", { url: pathToFileURL(join(here, "scena.html")).href });
  const { sessionId } = await send("Target.attachToTarget", { targetId, flatten: true });
  const page = (method, params) => send(method, params, sessionId);
  const run = async (expression) => {
    const { exceptionDetails, result } = await page("Runtime.evaluate", { expression, awaitPromise: true, returnByValue: true });
    if (exceptionDetails) throw new Error(exceptionDetails.exception?.description ?? exceptionDetails.text);
    return result.value;
  };
  await page("Emulation.setDeviceMetricsOverride", { width: 1920, height: 1080, deviceScaleFactor: 1, mobile: false });
  while (await run("document.readyState") !== "complete") await new Promise((r) => setTimeout(r, 50));
  await run(`data = ${JSON.stringify(data)}; Promise.all([...document.querySelectorAll(".card img")].map((i) => i.decode())).then(() => 1)`);
  const shoot = async (t, options) => {
    await run(`draw(${t})`);
    return Buffer.from((await page("Page.captureScreenshot", options)).data, "base64");
  };
  const close = () => new Promise((done) => { child.on("exit", done); send("Browser.close").catch(() => {}); });
  return { shoot, close };
}

const work = mkdtempSync(join(tmpdir(), "deer-video-"));
try {
  mkdirSync(dirname(target), { recursive: true });
  if (samples) {
    const b = await browser(join(work, "p"));
    for (const t of samples) writeFileSync(target.replace(/\.\w+$/, `-${t}.png`), await b.shoot(t, { format: "png" }));
    await b.close();
  } else {
    const total = LENGTH * FPS;
    await Promise.all(Array.from({ length: WORKERS }, async (_, w) => {
      const b = await browser(join(work, "p" + w));
      for (let f = Math.floor(total * w / WORKERS); f < Math.floor(total * (w + 1) / WORKERS); f++) {
        writeFileSync(join(work, `v${String(f).padStart(5, "0")}.jpg`), await b.shoot(f / FPS, { format: "jpeg", quality: 95 }));
      }
      await b.close();
    }));
    const wav = join(work, "musica.wav");
    for (const [command, args] of [
      [process.execPath, [join(here, "musica.mjs"), wav, String(LENGTH)]],
      ["ffmpeg", ["-v", "error", "-y", "-framerate", String(FPS), "-i", join(work, "v%05d.jpg"), "-i", wav,
        "-vf", "scale=out_color_matrix=bt709:out_range=tv,format=yuv420p", "-colorspace", "bt709", "-color_primaries", "bt709",
        "-color_trc", "bt709", "-c:v", "libx264", "-preset", "slow", "-crf", "25", "-af", "loudnorm=I=-16:TP=-1.5",
        "-ar", "48000", "-c:a", "aac", "-b:a", "160k", "-movflags", "+faststart", target]],
    ]) {
      if (spawnSync(command, args, { stdio: "inherit" }).status !== 0) throw new Error(command + " non è riuscito");
    }
  }
} finally {
  rmSync(work, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 });
}
