// Proliferate: a small QR code encoder (R21 connect). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later. Written for Proliferate from the public QR
// code standard (ISO/IEC 18004): byte mode (UTF-8), versions 1-10, error correction L/M/Q/H, all eight masks scored
// with the standard penalty rules. Runs in the page: the invite never goes to an outside QR service.
// qrMatrix(text, ecl) -> rows of booleans (true = dark); qrSvg(text, opts) -> an <svg> string.

const ECC_LEVELS = { L: 1, M: 0, Q: 3, H: 2 };   // format-info bits of each level
// error-correction codewords per block and number of blocks, by level and version (index 0 unused), versions 1-10
const ECC_PER_BLOCK = {
  L: [0, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18],
  M: [0, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26],
  Q: [0, 13, 22, 18, 26, 18, 24, 18, 22, 20, 24],
  H: [0, 17, 28, 22, 16, 22, 28, 26, 26, 24, 28],
};
const BLOCKS = {
  L: [0, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4],
  M: [0, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5],
  Q: [0, 1, 1, 2, 2, 4, 4, 6, 6, 8, 8],
  H: [0, 1, 1, 2, 4, 4, 4, 5, 6, 8, 8],
};
export const MAX_VERSION = 10;

// ------------------------------------------------------------------ GF(256), polynomial 0x11D
const EXP = new Uint8Array(512), LOG = new Uint8Array(256);
{
  let x = 1;
  for (let i = 0; i < 255; i++) { EXP[i] = x; LOG[x] = i; x <<= 1; if (x & 0x100) x ^= 0x11D; }
  for (let i = 255; i < 512; i++) EXP[i] = EXP[i - 255];
}
const gmul = (a, b) => (a && b ? EXP[LOG[a] + LOG[b]] : 0);

/** The Reed-Solomon error-correction bytes (n of them) for one block of data. */
export function rsRemainder(data, n) {
  let gen = [1];   // product of (x - a^i), i = 0..n-1, highest power first
  for (let i = 0; i < n; i++) {
    const next = new Array(gen.length + 1).fill(0);
    for (let j = 0; j < gen.length; j++) { next[j] ^= gen[j]; next[j + 1] ^= gmul(gen[j], EXP[i]); }
    gen = next;
  }
  const res = new Array(n).fill(0);
  for (const b of data) {
    const f = b ^ res.shift();
    res.push(0);
    for (let j = 0; j < n; j++) res[j] ^= gmul(gen[j + 1], f);
  }
  return res;
}

// ------------------------------------------------------------------ sizes
/** Modules left for data + error correction (everything but the function patterns). */
function rawModules(ver) {
  let r = (16 * ver + 128) * ver + 64;
  if (ver >= 2) {
    const na = Math.floor(ver / 7) + 2;
    r -= (25 * na - 10) * na - 55;
    if (ver >= 7) r -= 36;
  }
  return r;
}
const dataCodewords = (ver, ecl) => Math.floor(rawModules(ver) / 8) - ECC_PER_BLOCK[ecl][ver] * BLOCKS[ecl][ver];
export function alignmentPositions(ver) {
  if (ver === 1) return [];
  const na = Math.floor(ver / 7) + 2, size = ver * 4 + 17;
  const step = Math.ceil((ver * 4 + 4) / (na * 2 - 2)) * 2;
  const out = [6];
  for (let p = size - 7; out.length < na; p -= step) out.splice(1, 0, p);
  return out;
}
function bch(value, poly, polyBits, totalBits) {
  let v = value << (polyBits - 1);
  for (let i = totalBits - 1; i >= polyBits - 1; i--) if ((v >>> i) & 1) v ^= poly << (i - (polyBits - 1));
  return (value << (polyBits - 1)) | v;
}
/** The 15 format bits (level + mask, BCH-protected, masked with 0x5412). */
export const formatBits = (ecl, mask) => bch((ECC_LEVELS[ecl] << 3) | mask, 0x537, 11, 15) ^ 0x5412;
/** The 18 version bits (versions 7+). */
export const versionBits = ver => bch(ver, 0x1F25, 13, 18);

// ------------------------------------------------------------------ encoder
const MASKS = [
  (x, y) => (x + y) % 2 === 0,
  (x, y) => y % 2 === 0,
  (x, y) => x % 3 === 0,
  (x, y) => (x + y) % 3 === 0,
  (x, y) => (Math.floor(x / 3) + Math.floor(y / 2)) % 2 === 0,
  (x, y) => (x * y) % 2 + (x * y) % 3 === 0,
  (x, y) => ((x * y) % 2 + (x * y) % 3) % 2 === 0,
  (x, y) => ((x + y) % 2 + (x * y) % 3) % 2 === 0,
];

/** The QR code for text as rows of booleans (true = dark), with no quiet zone. Throws if the text is too long. */
export function qrMatrix(text, ecl = 'M') {
  if (!ECC_LEVELS.hasOwnProperty(ecl)) throw new Error('Unknown error-correction level ' + ecl);
  const bytes = [...new TextEncoder().encode(String(text))];
  let ver = 1;
  for (; ver <= MAX_VERSION; ver++) if (4 + (ver < 10 ? 8 : 16) + bytes.length * 8 <= dataCodewords(ver, ecl) * 8) break;
  if (ver > MAX_VERSION) throw new Error('Too long for a QR code here');
  const cap = dataCodewords(ver, ecl);
  // the bit stream: mode 0100 (bytes), count, the bytes, terminator, padding
  const bits = [];
  const put = (v, n) => { for (let i = n - 1; i >= 0; i--) bits.push((v >>> i) & 1); };
  put(4, 4); put(bytes.length, ver < 10 ? 8 : 16);
  bytes.forEach(b => put(b, 8));
  put(0, Math.min(4, cap * 8 - bits.length));
  while (bits.length % 8) bits.push(0);
  const data = [];
  for (let i = 0; i < bits.length; i += 8) data.push(bits.slice(i, i + 8).reduce((a, b) => (a << 1) | b, 0));
  for (let p = 0; data.length < cap; p ^= 1) data.push(p ? 0x11 : 0xEC);
  // split into blocks, add error correction, interleave
  const nb = BLOCKS[ecl][ver], ecLen = ECC_PER_BLOCK[ecl][ver], raw = Math.floor(rawModules(ver) / 8);
  const shortLen = Math.floor(raw / nb), nShort = nb - (raw % nb);
  const blocks = [];
  for (let i = 0, k = 0; i < nb; i++) {
    const len = shortLen - ecLen + (i < nShort ? 0 : 1);
    const d = data.slice(k, k + len);
    k += len;
    blocks.push({ d, e: rsRemainder(d, ecLen) });
  }
  const all = [];
  for (let i = 0; i <= shortLen - ecLen; i++) for (const b of blocks) if (i < b.d.length) all.push(b.d[i]);
  for (let i = 0; i < ecLen; i++) for (const b of blocks) all.push(b.e[i]);

  // the function patterns
  const size = ver * 4 + 17;
  const m = Array.from({ length: size }, () => new Array(size).fill(false));
  const fn = Array.from({ length: size }, () => new Array(size).fill(false));
  const set = (x, y, dark) => { m[y][x] = dark; fn[y][x] = true; };
  for (let i = 0; i < size; i++) { set(6, i, i % 2 === 0); set(i, 6, i % 2 === 0); }   // timing
  for (const [cx, cy] of [[3, 3], [size - 4, 3], [3, size - 4]]) {   // finders + separators
    for (let dy = -4; dy <= 4; dy++) for (let dx = -4; dx <= 4; dx++) {
      const x = cx + dx, y = cy + dy, d = Math.max(Math.abs(dx), Math.abs(dy));
      if (x >= 0 && x < size && y >= 0 && y < size) set(x, y, d !== 2 && d !== 4);
    }
  }
  const al = alignmentPositions(ver), last = al.length - 1;
  for (let i = 0; i < al.length; i++) for (let j = 0; j < al.length; j++) {
    if ((i === 0 && j === 0) || (i === 0 && j === last) || (i === last && j === 0)) continue;
    for (let dy = -2; dy <= 2; dy++) for (let dx = -2; dx <= 2; dx++) set(al[i] + dx, al[j] + dy, Math.max(Math.abs(dx), Math.abs(dy)) !== 1);
  }
  const drawFormat = mask => {
    const f = formatBits(ecl, mask), b = i => ((f >>> i) & 1) === 1;
    for (let i = 0; i <= 5; i++) set(8, i, b(i));
    set(8, 7, b(6)); set(8, 8, b(7)); set(7, 8, b(8));
    for (let i = 9; i < 15; i++) set(14 - i, 8, b(i));
    for (let i = 0; i < 8; i++) set(size - 1 - i, 8, b(i));
    for (let i = 8; i < 15; i++) set(8, size - 15 + i, b(i));
    set(8, size - 8, true);   // the dark module
  };
  drawFormat(0);   // reserve the format areas
  if (ver >= 7) {
    const v = versionBits(ver);
    for (let i = 0; i < 18; i++) {
      const a = size - 11 + (i % 3), b = Math.floor(i / 3), dark = ((v >>> i) & 1) === 1;
      set(a, b, dark); set(b, a, dark);
    }
  }
  // the data, in the two-column zigzag from the bottom right
  let i = 0;
  for (let right = size - 1; right >= 1; right -= 2) {
    if (right === 6) right = 5;
    for (let vert = 0; vert < size; vert++) for (let j = 0; j < 2; j++) {
      const x = right - j, up = ((right + 1) & 2) === 0, y = up ? size - 1 - vert : vert;
      if (!fn[y][x] && i < all.length * 8) { m[y][x] = ((all[i >>> 3] >>> (7 - (i & 7))) & 1) === 1; i++; }
    }
  }
  // try every mask, keep the one with the lowest penalty
  const apply = k => { for (let y = 0; y < size; y++) for (let x = 0; x < size; x++) if (!fn[y][x] && MASKS[k](x, y)) m[y][x] = !m[y][x]; };
  let best = 0, bestScore = Infinity;
  for (let k = 0; k < 8; k++) {
    apply(k); drawFormat(k);
    const s = penalty(m);
    if (s < bestScore) { bestScore = s; best = k; }
    apply(k);   // undo (XOR)
  }
  apply(best); drawFormat(best);
  return m;
}

/** The standard penalty score (lower is easier to scan). */
function penalty(m) {
  const n = m.length;
  let score = 0, dark = 0;
  const line = get => {
    let run = 1, s = 0, seq = '';
    for (let i = 0; i < n; i++) {
      seq += get(i) ? '1' : '0';
      if (i > 0) {
        if (get(i) === get(i - 1)) { run++; if (run === 5) s += 3; else if (run > 5) s += 1; }
        else run = 1;
      }
    }
    const padded = '0000' + seq + '0000';
    for (let k = padded.indexOf('1011101'); k >= 0; k = padded.indexOf('1011101', k + 1)) {
      if (padded.slice(k - 4, k) === '0000' || padded.slice(k + 7, k + 11) === '0000') s += 40;
    }
    return s;
  };
  for (let y = 0; y < n; y++) score += line(x => m[y][x]);
  for (let x = 0; x < n; x++) score += line(y => m[y][x]);
  for (let y = 0; y < n - 1; y++) for (let x = 0; x < n - 1; x++) {
    const c = m[y][x];
    if (c === m[y][x + 1] && c === m[y + 1][x] && c === m[y + 1][x + 1]) score += 3;
  }
  for (const row of m) for (const c of row) if (c) dark++;
  score += Math.floor(Math.abs(dark * 20 - n * n * 10) / (n * n)) * 10;
  return score;
}

/** An <svg> of the QR code (dark modules on a light square with a 4-module quiet zone; it must stay light for cameras). */
export function qrSvg(text, { ecl = 'M', size = 200, label = 'QR code' } = {}) {
  const m = qrMatrix(text, ecl), n = m.length, q = 4, all = n + q * 2;
  let d = '';
  for (let y = 0; y < n; y++) for (let x = 0; x < n; x++) if (m[y][x]) d += `M${x + q} ${y + q}h1v1h-1z`;
  const lab = String(label).replace(/[&<>"']/g, c => `&#${c.charCodeAt(0)};`);
  return `<svg class="qr" xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${all} ${all}" width="${size}" height="${size}" role="img" aria-label="${lab}" shape-rendering="crispEdges"><rect width="${all}" height="${all}" fill="#fff"/><path d="${d}" fill="#000"/></svg>`;
}
