#!/usr/bin/env node
/**
 * Reads the rotation written in an MP4/MOV track header (`tkhd` matrix) and prints it in degrees.
 *
 * Why a separate tool: the video editor's Rotate is a container orientation hint, not a pixel
 * operation, so the only honest proof is the file's own matrix. `MediaMetadataRetriever` inside the
 * app would prove the app agrees with itself; this reads the bytes.
 *
 * Usage:
 *   node tools/measure/mp4-rotation.mjs <file.mp4> [more.mp4 ...]
 *   adb pull /sdcard/Movies/Gallery/foo-trim.mp4 && node tools/measure/mp4-rotation.mjs foo-trim.mp4
 */
import { readFileSync } from "node:fs";

const files = process.argv.slice(2);
if (!files.length) {
  console.error("usage: node tools/measure/mp4-rotation.mjs <file.mp4> [...]");
  process.exit(2);
}

for (const file of files) {
  try {
    const bytes = readFileSync(file);
    const rotation = rotationOf(bytes);
    if (rotation == null) {
      console.error(`${file}: no video track header found`);
      process.exit(1);
    }
    console.log(`${file}: rotation=${rotation.degrees}° track=${rotation.trackId}`);
  } catch (error) {
    console.error(`${file}: ${error.message}`);
    process.exit(1);
  }
}

function rotationOf(bytes) {
  const moov = findBox(bytes, 0, bytes.length, "moov");
  if (!moov) return null;
  let result = null;
  for (const trak of eachBox(bytes, moov.bodyStart, moov.end, "trak")) {
    const tkhd = findBox(bytes, trak.bodyStart, trak.end, "tkhd");
    if (!tkhd) continue;
    // hdlr inside this trak decides whether it is video.
    const mdia = findBox(bytes, trak.bodyStart, trak.end, "mdia");
    const hdlr = mdia && findBox(bytes, mdia.bodyStart, mdia.end, "hdlr");
    const handler = hdlr ? readFourCC(bytes, hdlr.bodyStart + 8) : "vide";
    if (handler !== "vide") continue;
    const parsed = parseTkhd(bytes, tkhd);
    if (!result) result = parsed;
  }
  return result;
}

function parseTkhd(bytes, box) {
  let p = box.bodyStart;
  const version = bytes[p];
  p += 4; // version + flags
  if (version === 1) {
    p += 8 + 8; // creation, modification
    const trackId = bytes.readUInt32BE(p);
    p += 4 + 4; // track id, reserved
    p += 8; // duration
    p += 8 + 2 + 2 + 2 + 2; // reserved, layer, alt group, volume, reserved
    return matrixAt(bytes, p, trackId);
  }
  p += 4 + 4; // creation, modification
  const trackId = bytes.readUInt32BE(p);
  p += 4 + 4; // track id, reserved
  p += 4; // duration
  p += 8 + 2 + 2 + 2 + 2; // reserved, layer, alt group, volume, reserved
  return matrixAt(bytes, p, trackId);
}

function matrixAt(bytes, p, trackId) {
  // 9 fixed-point 16.16 values: a b u c d v x y w
  const value = (offset) => bytes.readInt32BE(offset) / 65536;
  const a = value(p);
  const b = value(p + 4);
  const c = value(p + 12);
  const d = value(p + 16);
  const degrees = normalize(Math.round((Math.atan2(b, a) * 180) / Math.PI / 90) * 90);
  // A mirrored matrix (a*d - b*c < 0) cannot be expressed as rotation alone; report it.
  const mirrored = a * d - b * c < 0;
  return { degrees: mirrored ? `${degrees}° (mirrored)` : degrees, trackId };
}

function normalize(degrees) {
  return ((degrees % 360) + 360) % 360;
}

function readFourCC(bytes, offset) {
  return bytes.toString("latin1", offset, offset + 4);
}

/** Finds the first box of [type] whose body lies in [start, end). */
function findBox(bytes, start, end, type) {
  for (const box of eachBox(bytes, start, end)) {
    if (box.type === type) return box;
  }
  return null;
}

function* eachBox(bytes, start, end, onlyType) {
  let p = start;
  while (p + 8 <= end) {
    const size = bytes.readUInt32BE(p);
    const type = bytes.toString("latin1", p + 4, p + 8);
    const header = size === 1 ? 16 : 8;
    const bodyStart = p + header;
    const boxEnd = size === 1 ? Number(bytes.readBigUInt64BE(p + 8)) + p : p + size;
    if (size === 0) break;
    if (size < header || boxEnd > end) break;
    if (!onlyType || type === onlyType) yield { type, bodyStart, end: boxEnd };
    p = boxEnd;
  }
}
