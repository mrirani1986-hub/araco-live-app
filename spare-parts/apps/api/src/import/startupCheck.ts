import crypto from 'node:crypto';
import fs from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { env } from '../env.js';
import { prisma } from '../lib/prisma.js';

/**
 * Quick start-up check. Every importer is idempotent, but to find that out it reads and hashes all source files
 * (close to 900 MB), which made each start of the app slow and kept the computer busy. Here only the list of source
 * files (path, size, modification time) and the importer code itself are fingerprinted, which takes well under a
 * second. When the fingerprint matches the one saved after the last complete import, the import step is skipped.
 * Any added, removed or changed source file, or a new app version, gives a new fingerprint and the full (still
 * idempotent) import runs as before. Nothing is deleted: each fingerprint is one row in source_files (kind STARTUP_CHECK).
 */
export const STARTUP_KIND = 'STARTUP_CHECK';

async function walk(dir: string, out: string[]) {
  const entries = await fs.readdir(dir, { withFileTypes: true }).catch(() => []);
  for (const e of entries) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) await walk(p, out);
    else if (e.isFile()) out.push(p);
  }
}

export async function startupFingerprint(sourceDir = env.sourceDir) {
  const h = crypto.createHash('sha256');
  const files: string[] = [];
  await walk(sourceDir, files);
  files.sort();
  for (const f of files) {
    const st = await fs.stat(f);
    h.update(`${path.relative(sourceDir, f).split(path.sep).join('/')}\0${st.size}\0${Math.trunc(st.mtimeMs)}\n`);
  }
  // the importer code: a new app version may import more from the same files
  const importDir = path.dirname(fileURLToPath(import.meta.url));
  const code: string[] = [];
  await walk(importDir, code);
  for (const f of code.sort()) h.update(await fs.readFile(f));
  return `startup:${h.digest('hex')}`;
}

/** True when the source files and importers are unchanged since the last complete import and the data is there. */
export async function importUpToDate(fingerprint: string) {
  const [mark, parts] = await Promise.all([
    prisma.sourceFile.findUnique({ where: { sha256: fingerprint } }),
    prisma.part.count(),
  ]);
  return Boolean(mark) && parts > 0;
}

export async function saveFingerprint(fingerprint: string) {
  await prisma.sourceFile.upsert({
    where: { sha256: fingerprint }, update: {},
    create: { fileName: 'start-up check', kind: STARTUP_KIND, sha256: fingerprint, storedPath: 'source-data/',
      properties: { note: 'All source files were imported or already imported at this point; the next start skips the import while nothing changes.' } },
  });
}
