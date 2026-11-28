import { prisma } from '../lib/prisma.js';
import { seedBase } from './seed.js';
import { importSourceWorkbook } from './source.js';
import { importImerCatalogues } from './imer.js';
import { importDtCatalogue } from './dt.js';
import { importDtFlipbooks } from './dtFlipbook.js';
import { importFleet } from './fleet.js';
import { importVehicles } from './vehicles.js';
import { importSanyCatalogues } from './sany.js';
import { importIngcoCatalogue } from './ingco.js';
import { importUpToDate, saveFingerprint, startupFingerprint } from './startupCheck.js';

// Usage: npm run import:source [-- --dry-run] [-- --full]
// Skips everything when no source file and no importer changed since the last complete import (see startupCheck.ts);
// --full or FORCE_IMPORT=1 runs every importer anyway (they stay idempotent).
const dryRun = process.argv.includes('--dry-run');
const full = process.argv.includes('--full') || process.env.FORCE_IMPORT === '1';
try {
  const started = Date.now();
  const fingerprint = await startupFingerprint();
  if (!dryRun && !full && await importUpToDate(fingerprint)) {
    console.log(`Source data unchanged since the last import; import skipped (${Date.now() - started} ms).`);
  } else {
    await seedBase();
    const res = await importSourceWorkbook(null, { dryRun });
    console.log(JSON.stringify({ dryRun, ...res }, null, 2));
    if (!dryRun) console.log(JSON.stringify({ imer: await importImerCatalogues(null) }, null, 2));
    if (!dryRun) console.log(JSON.stringify({ dt: await importDtCatalogue(null) }, null, 2));
    if (!dryRun) console.log(JSON.stringify({ dtOnline: await importDtFlipbooks(null) }, null, 2));
    if (!dryRun) console.log(JSON.stringify({ fleet: await importFleet(null) }, null, 2));
    if (!dryRun) console.log(JSON.stringify({ vehicles: await importVehicles(null) }, null, 2));
    if (!dryRun) console.log(JSON.stringify({ sany: await importSanyCatalogues(null) }, null, 2));
    if (!dryRun) console.log(JSON.stringify({ ingco: await importIngcoCatalogue(null) }, null, 2));
    if (!dryRun) await saveFingerprint(fingerprint);
  }
} catch (e) {
  console.error(e);
  process.exitCode = 1;
} finally {
  await prisma.$disconnect();
}
