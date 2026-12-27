// La musica del video del README, composta qui: nessun campione e nessun brano di altri.
// 120 battute al minuto, quindi una misura dura 2 secondi: le scene cambiano sulle misure.
//   node scripts/video/musica.mjs <uscita.wav> <secondi>
import { writeFileSync } from "node:fs";

const [, , out, length] = process.argv;
const RATE = 44100, BAR = 2, BEAT = 0.5, SECONDS = Number(length), N = Math.ceil(SECONDS * RATE);
const BARS = Math.floor(SECONDS / BAR);
const bus = () => [new Float32Array(N), new Float32Array(N)];
const music = bus(), drums = bus(), send = bus();
const hz = (midi) => 440 * 2 ** ((midi - 69) / 12);
let seed = 11;
const noise = () => ((seed = (seed * 16807) % 2147483647) / 1073741823.5) - 1;

function voice(bus, at, seconds, pan, wet, sample) {
  const from = Math.round(at * RATE), count = Math.min(Math.round(seconds * RATE), N - from);
  const left = Math.cos((pan + 1) * Math.PI / 4), right = Math.sin((pan + 1) * Math.PI / 4);
  for (let i = 0; i < count; i++) {
    const v = sample(i / RATE, i);
    bus[0][from + i] += v * left;
    bus[1][from + i] += v * right;
    send[0][from + i] += v * left * wet;
    send[1][from + i] += v * right * wet;
  }
}
const saw = (phase) => 2 * (phase - Math.floor(phase + 0.5));
const lowpass = () => {
  let a = 0, b = 0;
  return (x, cutoff) => {
    const k = 1 - Math.exp(-2 * Math.PI * cutoff / RATE);
    a += k * (x - a);
    b += k * (a - b);
    return b;
  };
};

// Fa maggiore 7, sol, la minore 7, mi minore 7: aperto, mai triste, e gira da solo.
const CHORDS = [[53, 57, 60, 64], [55, 59, 62, 67], [57, 60, 64, 67], [52, 55, 59, 62]];
const BASS = [41, 43, 45, 40];
const last = BARS - 3;
// Dove il ritmo si ferma per due misure: l'assistente entra in scena, poi la produzione.
const CALM = [13, 34];

function pad(at, notes, seconds, level, bright) {
  notes.forEach((note, n) => [-0.07, 0.07].forEach((detune, d) => {
    const f = hz(note + detune), filter = lowpass();
    voice(music, at, seconds + 0.8, d ? 0.6 : -0.6, 0.5, (t) => {
      const env = Math.min(1, t / 0.5) * Math.min(1, Math.max(0, (seconds + 0.8 - t) / 0.8));
      return filter(saw(f * t + n * 0.3), bright * (0.7 + 0.3 * Math.sin(0.8 * (at + t)))) * env * level;
    });
  }));
}
function pluck(at, note, level, pan) {
  const f = hz(note);
  for (const [delay, gain, side] of [[0, 1, pan], [0.375, 0.34, -pan], [0.75, 0.14, pan]]) {
    if (at + delay < SECONDS) {
      voice(music, at + delay, 0.9, side, 0.35, (t) => gain * level * Math.exp(-6.5 * t) * Math.min(1, t / 0.003)
        * (Math.sin(2 * Math.PI * f * t) + 0.35 * Math.sin(4 * Math.PI * f * t) * Math.exp(-9 * t)
          + 0.12 * Math.sin(12 * Math.PI * f * t) * Math.exp(-28 * t)));
    }
  }
}
function bass(at, note, seconds, level) {
  const f = hz(note), filter = lowpass();
  voice(music, at, seconds, 0, 0, (t) => Math.min(1, t / 0.008) * Math.min(1, (seconds - t) / 0.05) * level
    * (0.8 * Math.sin(2 * Math.PI * f * t) + 0.5 * filter(saw(f * t), 420)));
}
const kicks = [];
function kick(at, level) {
  kicks.push(at);
  let phase = 0;
  voice(drums, at, 0.34, 0, 0, (t) => {
    phase += (46 + 110 * Math.exp(-32 * t)) / RATE;
    return Math.sin(2 * Math.PI * phase) * Math.exp(-9 * t) * level;
  });
}
function hat(at, level, decay, pan) {
  let before = 0;
  voice(drums, at, 0.2, pan, 0.05, (t) => {
    const x = noise(), v = x - before;
    before = x;
    return v * Math.exp(-decay * t) * level;
  });
}
function clap(at, level) {
  const band = lowpass();
  voice(drums, at, 0.3, 0.05, 0.4, (t) => {
    const x = noise(), hits = [0, 0.011, 0.022].reduce((s, d) => s + (t >= d ? Math.exp(-90 * (t - d)) : 0), 0);
    return (x - band(x, 900)) * (0.35 * hits + 0.4 * Math.exp(-17 * t)) * level;
  });
}
function riser(at, seconds, level) {
  const filter = lowpass();
  voice(music, at, seconds, 0, 0.4, (t) => filter(noise(), 300 + 6500 * (t / seconds) ** 2) * (t / seconds) ** 2 * level);
}

const ARP = [0, 2, 1, 3, 2, 1, 3, 2];
for (let bar = 0; bar < BARS; bar++) {
  const at = bar * BAR, chord = CHORDS[bar % 4], calm = CALM.some((c) => bar === c || bar === c + 1), end = bar >= last;
  if (end && bar > last) continue;
  pad(at, chord, end ? 5 : BAR, bar < 2 ? 0.05 : 0.042, end ? 1100 : 700 + Math.min(bar, 12) * 90);
  if (end) {
    chord.forEach((note, i) => pluck(at + i * 0.125, note + 12, 0.16, i % 2 ? 0.4 : -0.4));
    bass(at, BASS[bar % 4], 3, 0.3);
    kick(at, 0.7);
    continue;
  }
  for (let step = 0; step < 8; step++) {
    if (bar < 1) break;
    const lift = bar >= 10 && bar % 2 && step > 5 ? 24 : 12;
    pluck(at + step * BEAT / 2, chord[ARP[step]] + lift, step % 4 ? 0.1 : 0.14, step % 2 ? 0.5 : -0.5);
  }
  if (bar >= 2 && !calm) {
    for (let beat = 0; beat < 4; beat++) kick(at + beat * BEAT, 0.72);
  }
  if (bar >= 4) {
    for (const [offset, held] of calm ? [[0, 1.9]] : [[0, 0.42], [0.75, 0.2], [1, 0.42], [1.75, 0.22]]) {
      bass(at + offset, BASS[bar % 4] + (offset === 1.75 ? 12 : 0), held, 0.27);
    }
  }
  if (bar >= 6 && !calm) {
    for (let step = 0; step < 8; step++) hat(at + step * BEAT / 2, step % 2 ? 0.075 : 0.03, step % 2 ? 34 : 70, 0.25);
    clap(at + BEAT, 0.3);
    clap(at + 3 * BEAT, 0.3);
  }
  if (bar >= 14 && !calm) {
    [[0, 3], [0.75, 2], [1.25, 1]].forEach(([offset, i]) => pluck(at + offset, chord[i] + 24, 0.07, 0));
  }
}
riser(2, 2, 0.12);
CALM.forEach((bar) => riser((bar + 1) * BAR, 2, 0.16));
riser((last - 1) * BAR, 2, 0.12);

// La cassa abbassa per un attimo il resto: il ritmo respira.
const duck = new Float32Array(N).fill(1);
for (const at of kicks) {
  const from = Math.round(at * RATE);
  for (let i = 0; i < 0.3 * RATE && from + i < N; i++) duck[from + i] = Math.min(duck[from + i], 0.45 + 0.55 * (i / (0.3 * RATE)));
}
// Riverbero: quattro pettini in parallelo e due passa-tutto per canale.
function reverb(input, spread) {
  const wet = new Float32Array(N);
  for (const size of [1557, 1617, 1491, 1422]) {
    const line = new Float32Array(size + spread);
    let at = 0, damp = 0;
    for (let i = 0; i < N; i++) {
      const v = line[at];
      damp += 0.45 * (v - damp);
      line[at] = input[i] + damp * 0.86;
      wet[i] += v * 0.25;
      at = (at + 1) % line.length;
    }
  }
  for (const size of [225, 556]) {
    const line = new Float32Array(size + spread);
    let at = 0;
    for (let i = 0; i < N; i++) {
      const v = line[at], x = wet[i];
      line[at] = x + v * 0.5;
      wet[i] = v - x * 0.5;
      at = (at + 1) % line.length;
    }
  }
  return wet;
}
const wav = Buffer.alloc(44 + N * 4);
const header = [["RIFF", 36 + N * 4], "WAVEfmt "];
wav.write(header[0][0], 0); wav.writeUInt32LE(header[0][1], 4); wav.write(header[1], 8);
wav.writeUInt32LE(16, 16); wav.writeUInt16LE(1, 20); wav.writeUInt16LE(2, 22); wav.writeUInt32LE(RATE, 24);
wav.writeUInt32LE(RATE * 4, 28); wav.writeUInt16LE(4, 32); wav.writeUInt16LE(16, 34); wav.write("data", 36);
wav.writeUInt32LE(N * 4, 40);
[0, 1].forEach((side) => {
  const wet = reverb(send[side], side * 23);
  for (let i = 0; i < N; i++) {
    const t = i / RATE, fade = Math.min(1, t / 0.4) * Math.min(1, (SECONDS - t) / 2.5);
    const v = Math.tanh(((music[side][i] + wet[i] * 0.55) * duck[i] + drums[side][i] * 0.8) * 1.15) * fade;
    wav.writeInt16LE(Math.round(Math.max(-1, Math.min(1, v)) * 32000), 44 + i * 4 + side * 2);
  }
});
writeFileSync(out, wav);
