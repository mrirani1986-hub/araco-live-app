/**
 * Import fidelity (the workbook is fully represented), Excel import wizard,
 * exports, backups and error handling.
 */
import { beforeAll, describe, expect, it } from 'vitest';
import ExcelJS from 'exceljs';
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { adminClient, makeUser, type Client } from './helpers.js';
import { prisma } from '../src/lib/prisma.js';
import { importSourceWorkbook } from '../src/import/source.js';
import { IMER_DIR, importImerCatalogue } from '../src/import/imer.js';
import { DT_DIR, importDtCatalogue } from '../src/import/dt.js';
import { DT_ACTROS_DIR, DT_FLIPBOOKS, importDtFlipbook } from '../src/import/dtFlipbook.js';
import { importFleet } from '../src/import/fleet.js';
import { importVehicles, vinCheckDigitOk } from '../src/import/vehicles.js';
import { vehicleFit } from '../src/lib/vehicleFit.js';
import { SANY_DIR, SANY_PUMP_DIR, importSanyCatalogue } from '../src/import/sany.js';
const SANY_UPPER_DIR = 'sany-HNGJ1241009906';
import { INGCO_DIR, importIngcoCatalogue } from '../src/import/ingco.js';
import { sameSource, sha256 } from '../src/lib/storage.js';
import { env } from '../src/env.js';

let admin: Client;
beforeAll(async () => { admin = await adminClient(); });

const binary = (r: import('supertest').Test) => r.buffer(true).parse((res, cb) => { const c: Buffer[] = []; res.on('data', (d: Buffer) => c.push(d)); res.on('end', () => cb(null, Buffer.concat(c))); });

describe('Original workbook import', () => {
  it('keeps every row, code, name and quantity of the workbook', async () => {
    const rows = JSON.parse(fs.readFileSync(path.join(env.sourceDir, 'extracted/workbook/rows.json'), 'utf8')).rows;
    const wbSource = { sourceFile: { fileName: 'SPARE_PART_LIST.xlsx' } };
    expect(await prisma.sourceRecord.count({ where: wbSource })).toBe(rows.length);
    expect(await prisma.partUsage.count({ where: { sourceRecord: wbSource } })).toBe(rows.length);
    const codes = new Set(rows.map((r: { code: string }) => r.code));
    expect(await prisma.part.count({ where: { partNumber: { in: [...codes] as string[] } } })).toBe(codes.size);
    for (const r of rows) {
      const u = await prisma.partUsage.findFirstOrThrow({ where: { sourceRecord: { sourceRef: r.source_ref } }, include: { part: { include: { aliases: true } } } });
      expect(u.part.partNumber).toBe(r.code);
      expect(u.nameInSource).toBe(r.part_name);
      expect(u.part.aliases.map((a) => a.alias)).toContain(r.part_name);
      expect(u.installedRaw).toBe(r.pieces_raw == null ? null : String(r.pieces_raw));
      expect(u.recommendedRaw).toBe(r.spare_raw == null ? null : String(r.spare_raw));
    }
  });

  it('extracted all 34 pictures unchanged and linked them to assemblies', async () => {
    const images = JSON.parse(fs.readFileSync(path.join(env.sourceDir, 'extracted/workbook/images.json'), 'utf8'));
    const stored = await prisma.partImage.findMany({ where: { kind: 'DRAWING', NOT: [{ sourceRef: { startsWith: 'IMER-' } }, { sourceRef: { startsWith: 'SANY ' } }] } });
    expect(stored.length).toBe(images.length);
    for (const s of stored) {
      const buf = fs.readFileSync(path.join(env.storageDir, s.originalKey ?? s.storageKey));
      expect(crypto.createHash('sha256').update(buf).digest('hex')).toBe(s.sha256);
      expect(s.assemblyId).not.toBeNull();
    }
    expect(new Set(stored.map((s) => s.sha256))).toEqual(new Set(images.map((i: { sha256: string }) => i.sha256)));
  });

  it('is idempotent and never modifies the original file', async () => {
    const wb = path.join(env.sourceDir, 'original/SPARE_PART_LIST.xlsx');
    const before = crypto.createHash('sha256').update(fs.readFileSync(wb)).digest('hex');
    const res = await importSourceWorkbook(null);
    expect(res.status).toBe('ALREADY_IMPORTED');
    expect(crypto.createHash('sha256').update(fs.readFileSync(wb)).digest('hex')).toBe(before);
    const sums = fs.readFileSync(path.join(env.sourceDir, 'original/SHA256SUMS'), 'utf8');
    expect(sums).toContain(before);
  });

  it('flags data-quality issues instead of hiding them', async () => {
    const pn = await prisma.part.findUniqueOrThrow({ where: { partNumber: 'E19846' } });
    expect(pn.reviewFlags).toContain('NAME_UNCLEAR');
    const valve = await prisma.part.findUniqueOrThrow({ where: { partNumber: 'E19778' }, include: { aliases: true } });
    expect(valve.name).toBe('PNEUMATIC VALVE');
    expect(valve.aliases.map((a) => a.alias).sort()).toEqual(['PENEUMATIC VALVE', 'PNEUMATIC VALVE']);
    expect((await prisma.part.findUniqueOrThrow({ where: { partNumber: 'E22667' } })).createdFrom).toBe('CAPTION');
  });
});

describe('IMER catalogue import (CR_LIBANO_74_2010.pdf)', () => {
  const cat = JSON.parse(fs.readFileSync(path.join(env.sourceDir, 'extracted', IMER_DIR, 'catalogue.json'), 'utf8'));

  it('keeps every catalogue line with its page, position, code, wording and quantity', async () => {
    const pdf = { sourceFile: { fileName: 'CR_LIBANO_74_2010.pdf' } };
    expect(await prisma.sourceRecord.count({ where: pdf })).toBe(cat.lines.length);
    const eq = await prisma.equipment.findUniqueOrThrow({ where: { code: 'IMER-10090213' }, include: { manufacturer: true, assemblies: true } });
    expect(eq).toMatchObject({ serialNumber: '10090213', name: 'IMER LOGIK 2WXL 4/10 (S/N 10090213)' });
    expect(eq.manufacturer?.name).toBe('IMER (ORU)');
    expect(eq.assemblies.length).toBe(22);
    for (const l of cat.lines) {
      if (l.kind === 'PART') {
        const u = await prisma.partUsage.findFirstOrThrow({ where: { sourceRecord: { sourceRef: l.source_ref } }, include: { part: { include: { aliases: true } }, assembly: true } });
        expect(u.part.partNumber).toBe(l.code);
        expect(u.nameInSource).toBe(l.description);
        expect(u.part.aliases.map((a) => a.alias)).toContain(l.description);
        expect(u.position).toBe(l.position);
        expect(u.installedRaw).toBe(l.qty_raw || null);
        expect(u.assembly.name.startsWith(`${l.section} - `)).toBe(true);
      } else if (l.description !== '-') {
        const i = await prisma.assemblyInfoLine.findFirstOrThrow({ where: { sourceRecord: { sourceRef: l.source_ref } } });
        expect(i.description).toBe(l.description);
      } else {
        expect(await prisma.sourceRecord.count({ where: { sourceRef: l.source_ref } })).toBe(1); // kept verbatim, not shown
      }
    }
    // Spot checks against the printed book
    const scraper = await prisma.partUsage.findFirstOrThrow({ where: { part: { partNumber: 'L1001401' }, assembly: { equipmentId: eq.id } }, include: { assembly: true } });
    expect(scraper).toMatchObject({ position: '9/2', installedRaw: '7' });
    expect(scraper.assembly.name).toBe('4 - AGGREGATES CONVEYOR BELT');
    expect((await prisma.part.findUniqueOrThrow({ where: { partNumber: '86801000' } })).unit).toBe('M');
  });

  it('imports the other IMER books line by line (LIBANO 76, 77, 79), one plant per serial number', async () => {
    const books = fs.readdirSync(path.join(env.sourceDir, 'extracted')).filter((d) => d.startsWith('imer-') && d !== IMER_DIR);
    expect(books.sort()).toEqual(['imer-11010013', 'imer-11060151', 'imer-12010006']);
    for (const b of books) {
      const c = JSON.parse(fs.readFileSync(path.join(env.sourceDir, 'extracted', b, 'catalogue.json'), 'utf8'));
      const pdf = fs.readFileSync(path.join(env.sourceDir, c.meta.source_file));
      expect(crypto.createHash('sha256').update(pdf).digest('hex')).toBe(c.meta.sha256);
      const eq = await prisma.equipment.findUniqueOrThrow({ where: { code: c.meta.equipment_code }, include: { assemblies: true } });
      expect(eq).toMatchObject({ serialNumber: c.meta.serial_number, name: c.meta.equipment_name });
      expect(eq.assemblies.length).toBe(c.sections.length);
      expect(await prisma.sourceRecord.count({ where: { sourceFile: { sha256: c.meta.sha256 } } })).toBe(c.lines.length);
      for (const l of c.lines) {
        if (l.kind === 'PART') {
          const u = await prisma.partUsage.findFirstOrThrow({ where: { sourceRecord: { sourceRef: l.source_ref } }, include: { part: { include: { aliases: true } }, assembly: true } });
          expect(u.part.partNumber).toBe(l.code);
          expect(u.nameInSource).toBe(l.description);
          expect(u.part.aliases.map((a) => a.alias)).toContain(l.description);
          expect(u.position).toBe(l.position);
          expect(u.assembly.equipmentId).toBe(eq.id);
          expect(u.issues.includes('highlighted_in_book')).toBe(!!l.highlighted);
        } else if (l.description !== '-') {
          expect((await prisma.assemblyInfoLine.findFirstOrThrow({ where: { sourceRecord: { sourceRef: l.source_ref } } })).description).toBe(l.description);
        }
      }
      expect(await prisma.partImage.count({ where: { assembly: { equipmentId: eq.id } } })).toBe(c.drawings.length);
    }
    // parts shared between books are one part with several usages
    const vib = await prisma.part.findUniqueOrThrow({ where: { partNumber: '24703100' }, include: { usages: { include: { assembly: { include: { equipment: true } } } } } });
    expect(new Set(vib.usages.map((u) => u.assembly.equipment.code))).toEqual(new Set(['IMER-10090213', 'IMER-11010013', 'IMER-11060151', 'IMER-12010006']));
    // book 77 reuses the gearbox transcription only because its scanned pages are byte-identical to book 74's
    expect(await prisma.partUsage.count({ where: { assembly: { equipment: { code: 'IMER-11060151' } }, issues: { has: 'transcribed_from_scan' } } })).toBe(92);
    // book 79 is multilingual: Italian names are searchable aliases; yellow rows are marked
    const cell = await prisma.part.findUniqueOrThrow({ where: { partNumber: 'M2500468' }, include: { aliases: true } });
    expect(cell.aliases.map((a) => a.alias)).toContain('CELLA DI CARICO A TRAZIONE');
    expect((await admin.get('/api/parts?q=cella%20di%20carico&pageSize=5')).body.total).toBeGreaterThan(0);
  });

  it('flags the transcribed gearbox pages and the "#" recommended spares', async () => {
    const oring = await prisma.part.findUniqueOrThrow({ where: { partNumber: '715303245A' }, include: { usages: { where: { assembly: { equipment: { code: 'IMER-10090213' } } }, include: { assembly: true } } } });
    expect(oring.reviewFlags).toContain('TRANSCRIBED_FROM_SCAN');
    expect(oring.isCritical).toBe(true);
    expect(oring.usages.map((u) => u.assembly.name).sort()).toEqual(['22 - GEARBOX RIGHT SIDE', '23 - GEARBOX LEFT SIDE']);
    expect(oring.usages.every((u) => u.recommendedRaw === '#')).toBe(true);
    // right/left angle gearboxes differ only in the bevel gear
    expect((await prisma.partUsage.findFirstOrThrow({ where: { part: { partNumber: '6667505240' }, assembly: { equipment: { code: 'IMER-10090213' } } }, include: { assembly: true } })).assembly.name).toBe('22 - GEARBOX RIGHT SIDE');
    expect((await prisma.partUsage.findFirstOrThrow({ where: { part: { partNumber: '6667505230' }, assembly: { equipment: { code: 'IMER-10090213' } } }, include: { assembly: true } })).assembly.name).toBe('23 - GEARBOX LEFT SIDE');
  });

  it('shows lines without a code as info only, and stores 22 upright drawings', async () => {
    const kit = await prisma.assemblyInfoLine.findMany({ where: { assembly: { name: '8 - PNEUMATIC UNIT COMPONENTS', equipment: { code: 'IMER-10090213' } }, position: '3' } });
    expect(kit.map((k) => k.description)).toEqual(['Pipe fitting 1/2"', 'Rapid discharge valve 1/2"', 'Silencer 1/2"', 'Nipple 1/2"']);
    const drawings = await prisma.partImage.findMany({ where: { sourceRef: { startsWith: 'IMER-10090213' }, assembly: { equipment: { code: 'IMER-10090213' } } } });
    expect(drawings.length).toBe(22);
    for (const d of drawings) {
      const buf = fs.readFileSync(path.join(env.storageDir, d.storageKey));
      expect(crypto.createHash('sha256').update(buf).digest('hex')).toBe(d.sha256);
    }
    const r = await admin.get(`/api/equipment/${drawings[0].assemblyId && (await prisma.assembly.findUniqueOrThrow({ where: { id: drawings[0].assemblyId } })).equipmentId}`);
    expect(r.status).toBe(200);
    expect(r.body.assemblies.some((a: { infoLines: unknown[] }) => a.infoLines.length > 0)).toBe(true);
  });

  it('is idempotent, checks the PDF checksum and never modifies it', async () => {
    const f = path.join(env.sourceDir, 'original/imer/CR_LIBANO_74_2010.pdf');
    const before = crypto.createHash('sha256').update(fs.readFileSync(f)).digest('hex');
    expect(before).toBe(cat.meta.sha256);
    expect((await importImerCatalogue(null)).status).toBe('ALREADY_IMPORTED');
    expect(crypto.createHash('sha256').update(fs.readFileSync(f)).digest('hex')).toBe(before);
    expect(fs.readFileSync(path.join(env.sourceDir, 'original/SHA256SUMS'), 'utf8')).toContain(before);
  });

  it('copies the catalogue to another plant of the same model', async () => {
    const src = await prisma.equipment.findUniqueOrThrow({ where: { code: 'IMER-10090213' } });
    const viewer = await makeUser(admin, 'VIEWER');
    expect((await viewer.post(`/api/equipment/${src.id}/copy`, { serialNumber: 'T-778' })).status).toBe(403);
    expect((await admin.post(`/api/equipment/${src.id}/copy`, {})).status).toBe(400);
    expect((await admin.post(`/api/equipment/${src.id}/copy`, { serialNumber: '10090213' })).status).toBe(400);
    expect((await admin.post(`/api/equipment/${src.id}/copy`, { serialNumber: '12010006' })).status).toBe(400); // has its own book
    const r = await admin.post(`/api/equipment/${src.id}/copy`, { serialNumber: 'T-777', location: 'Test site' });
    expect(r.status).toBe(201);
    expect(r.body).toMatchObject({ code: 'IMER-T-777', name: 'IMER LOGIK 2WXL 4/10 (S/N T-777)', serialNumber: 'T-777', copiedFromId: src.id });
    const count = async (id: number) => ({
      usages: await prisma.partUsage.count({ where: { assembly: { equipmentId: id } } }),
      info: await prisma.assemblyInfoLine.count({ where: { assembly: { equipmentId: id } } }),
      images: await prisma.partImage.count({ where: { assembly: { equipmentId: id } } }),
    });
    expect(await count(r.body.id)).toEqual(await count(src.id));
    expect((await admin.post(`/api/equipment/${src.id}/copy`, { serialNumber: 'T-777' })).status).toBe(400);
    expect((await admin.get(`/api/parts?q=T-777&pageSize=5`)).body.total).toBeGreaterThan(0);
  });
});

describe('DT Spare Parts catalogue for MAN TGA/TGS/TGX, TGL/TGM (scanned, read with OCR)', () => {
  const cat = JSON.parse(fs.readFileSync(path.join(env.sourceDir, 'extracted', DT_DIR, 'catalogue.json'), 'utf8'));

  it('imports every catalogue item with its DT number, MAN numbers, section and provenance', async () => {
    const eq = await prisma.equipment.findUniqueOrThrow({ where: { code: 'DT-MAN-TG' }, include: { manufacturer: true } });
    expect(eq.manufacturer?.name).toBe('MAN');
    for (const src of cat.meta.sources) {
      const buf = fs.readFileSync(path.join(env.sourceDir, src.file));
      expect(crypto.createHash('sha256').update(buf).digest('hex')).toBe(src.sha256);
    }
    const items = cat.items.filter((i: { dt: string | null }) => i.dt);
    expect(await prisma.sourceRecord.count({ where: { sourceRef: { startsWith: 'DT-MAN ' } } })).toBe(items.length);
    for (const it of items) {
      const u = await prisma.partUsage.findFirstOrThrow({ where: { sourceRecord: { sourceRef: it.source_ref } }, include: { part: { include: { aliases: true } }, assembly: true } });
      expect(u.part.partNumber).toBe(it.dt);
      expect(u.assembly.equipmentId).toBe(eq.id);
      expect(u.assembly.name.startsWith(`${it.section} - `)).toBe(true);
      expect(u.part.reviewFlags).toContain('TEXT_FROM_OCR');
      for (const r of it.replaces) expect(u.part.aliases.map((a) => a.alias)).toContain(r.number);
    }
    // quality: nearly every DT number is confirmed by its QR code
    expect(cat.quality.dt_from_qr / cat.quality.items).toBeGreaterThan(0.95);
  });

  it('finds a DT part by its MAN number, with or without dots, and shows its photo', async () => {
    const it = cat.items.find((i: { dt: string; photo?: string; replaces: { maker: string }[] }) => i.dt && i.photo && i.replaces.some((r) => r.maker === 'MAN'));
    const man = it.replaces.find((r: { maker: string }) => r.maker === 'MAN').number;
    for (const q of [man, man.replace(/\./g, '')]) {
      const r = await admin.get(`/api/parts?q=${encodeURIComponent(q)}&pageSize=10`);
      expect(r.body.items.map((p: { partNumber: string }) => p.partNumber)).toContain(it.dt);
    }
    const part = await prisma.part.findUniqueOrThrow({ where: { partNumber: it.dt }, include: { images: true } });
    expect(part.images.some((i) => i.isPrimary && i.kind === 'PHOTO')).toBe(true);
    expect(part.notes).toContain('not for invoices');
  });

  it('is imported file by file and never twice', async () => {
    expect((await importDtCatalogue(null)).status).toBe('ALREADY_IMPORTED');
    expect(await prisma.sourceFile.count({ where: { storedPath: { startsWith: 'source-data/original/dt/' } } })).toBe(cat.meta.sources.length);
  });
});

describe('Excel import wizard', () => {
  async function upload(kind: string, rows: (string | number | null)[][]) {
    const wb = new ExcelJS.Workbook();
    const ws = wb.addWorksheet('Sheet1');
    for (const r of rows) ws.addRow(r);
    const buf = Buffer.from(await wb.xlsx.writeBuffer());
    return admin.agent.post(`/api/imports/${kind}`).set('x-requested-with', 'araco-sp').attach('file', buf, 'test.xlsx');
  }

  it('previews, detects duplicates/errors/existing, and never overwrites silently', async () => {
    const r = await upload('PARTS', [
      ['Part Number', 'Part Name', 'Specification', 'Price'],
      ['E22110', 'SHAFT CHANGED NAME', 'Ø80 x 1200', 999],   // existing
      ['NEW-001', 'Test new part', 'M12', 5],                   // new
      ['NEW-001', 'Duplicate row', null, 1],                    // duplicate in file
      [null, 'Missing number', null, null],                     // error
      ['NEW-002', 'Bad price', null, 'abc'],                    // error
    ]);
    expect(r.status).toBe(201);
    const s = r.body.summary;
    expect([s.new, s.existing, s.duplicates, s.errors]).toEqual([1, 1, 1, 2]);
    const existingRow = s.rows.find((x: { data: { partNumber: string } }) => x.data.partNumber === 'E22110');
    expect(existingRow.action).toBe('SKIP');
    // correct an error row in the preview
    const fixed = await admin.patch(`/api/imports/${r.body.id}/rows/6`, { data: { standardPrice: 7 } });
    expect(fixed.body.summary.new).toBe(2);
    // choose "fill empty fields only" for the existing part
    await admin.patch(`/api/imports/${r.body.id}/rows/2`, { action: 'FILL_EMPTY' });
    const commit = await admin.post(`/api/imports/${r.body.id}/commit`, {});
    expect(commit.status).toBe(200);
    expect(commit.body.created).toBe(2);
    const shaft = await prisma.part.findUniqueOrThrow({ where: { partNumber: 'E22110' } });
    expect(shaft.name).toBe('SHAFT'); // non-empty value NOT overwritten
    expect(shaft.specification).toBe('Ø80 x 1200'); // empty field filled
    expect((await admin.post(`/api/imports/${r.body.id}/commit`, {})).status).toBe(409);
  });

  it('imports suppliers, prices and opening stock via the ledger', async () => {
    const s = await upload('SUPPLIERS', [['Supplier Name', 'Email', 'Currency', 'Tax Number'], ['Import Supplier LLC', 'a@b.example', 'USD', '3100001']]);
    await admin.post(`/api/imports/${s.body.id}/commit`, {});
    const p = await upload('SUPPLIER_PRICES', [['Supplier', 'Part Number', 'Price', 'Preferred'], ['Import Supplier LLC', 'E1003141', 77, 'yes']]);
    expect(p.body.summary.errors).toBe(0);
    await admin.post(`/api/imports/${p.body.id}/commit`, {});
    const st = await upload('STOCK', [['Part Number', 'Warehouse', 'Location', 'Quantity On Hand', 'Minimum Stock'], ['E1000150', 'MAIN', 'GENERAL', 6, 4], ['E1000150', 'MAIN', 'NOWHERE', 1, null]]);
    expect(st.body.summary.errors).toBe(1);
    const c = await admin.post(`/api/imports/${st.body.id}/commit`, {});
    expect(c.body.stockDocument).toMatch(/^ADJ-/);
    const part = await prisma.part.findUniqueOrThrow({ where: { partNumber: 'E1000150' }, include: { inventory: true } });
    expect(Number(part.inventory[0].onHand)).toBe(6);
    expect(await prisma.inventoryTransaction.count({ where: { partId: part.id, type: 'ADJUSTMENT' } })).toBe(1);
  });

  it('rejects files that are not Excel', async () => {
    const r = await admin.agent.post('/api/imports/PARTS').set('x-requested-with', 'araco-sp').attach('file', Buffer.from('hello'), 'x.csv');
    expect(r.status).toBe(400);
  });
});

describe('Exports', () => {
  for (const fmt of ['xlsx', 'csv', 'pdf']) {
    it(`exports parts to ${fmt}`, async () => {
      const r = await binary(admin.get(`/api/parts/export?format=${fmt}&q=bearing`));
      expect(r.status).toBe(200);
      expect((r.body as Buffer).length).toBeGreaterThan(200);
    });
  }
  it('exports inventory, suppliers, PRs, POs, audit and reports', async () => {
    for (const url of ['/api/inventory/export?format=xlsx', '/api/suppliers/export?format=csv', '/api/prs/export?format=xlsx', '/api/pos/export?format=pdf', '/api/audit/export?format=csv', '/api/reports/purchase-history?format=xlsx', '/api/reports/recommended-spares?format=pdf', '/api/grns/export?format=xlsx']) {
      const r = await binary(admin.get(url));
      expect(r.status, url).toBe(200);
    }
  });
  it('CSV export neutralises spreadsheet formulas', async () => {
    await admin.post('/api/suppliers', { name: '=HYPERLINK("http://evil")' });
    const r = await admin.get('/api/suppliers/export?format=csv');
    expect(r.text).toContain(`'=HYPERLINK`);
  });
});

describe('Search', () => {
  it('matches literally first and falls back to typo-tolerant search', async () => {
    const exact = (await admin.get('/api/parts?q=pneumatic&pageSize=5')).body;
    expect(exact.fuzzy).toBeUndefined();
    expect(exact.items[0].name).toMatch(/PNEUMATIC/);
    const typo = (await admin.get('/api/parts?q=pnuematic&pageSize=5')).body;
    expect(typo.fuzzy).toBe(true);
    expect(typo.total).toBeGreaterThan(0);
    // original misspelling from the workbook is still searchable
    expect((await admin.get('/api/parts?q=PENEUMATIC')).body.items.map((i: { partNumber: string }) => i.partNumber)).toContain('E19778');
  });
});

describe('Error handling', () => {
  it('returns clear validation errors', async () => {
    const r = await admin.post('/api/prs', { lines: [{ partId: 1, quantity: -5 }] });
    expect(r.status).toBe(400);
    expect(r.body.error).toBe('Validation failed');
    expect((await admin.get('/api/parts/999999')).status).toBe(404);
    expect((await admin.get('/api/parts/abc')).status).toBe(400);
    expect((await admin.get('/api/nope')).status).toBe(404);
  });
  it('rejects non-image uploads and path traversal', async () => {
    const r = await admin.agent.post('/api/parts/1/images').set('x-requested-with', 'araco-sp').attach('files', Buffer.from('not an image'), 'x.jpg');
    expect(r.status).toBe(400);
    expect((await admin.get('/api/files/images/../../package.json')).status).toBeGreaterThanOrEqual(400);
  });
  it('uploads a real picture (multiple per part) and makes a thumbnail', async () => {
    const sharp = (await import('sharp')).default;
    const png = await sharp({ create: { width: 64, height: 48, channels: 3, background: '#3366aa' } }).png().toBuffer();
    const webp = await sharp({ create: { width: 30, height: 30, channels: 3, background: '#aa3366' } }).webp().toBuffer();
    const r = await admin.agent.post('/api/parts/1/images').set('x-requested-with', 'araco-sp').attach('files', png, 'a.png').attach('files', webp, 'b.webp');
    expect(r.status).toBe(201);
    expect(r.body).toHaveLength(2);
    expect(r.body[0].isPrimary).toBe(true);
    const part = (await admin.get('/api/parts/1')).body;
    expect(part.images.length).toBe(2);
  });
});

describe('Backup and restore', () => {
  it('backs up, restores, and keeps a safety backup', async () => {
    const b = await admin.post('/api/backups', { label: 'test' });
    expect(b.status).toBe(201);
    const name = b.body.name as string;
    const extra = await admin.post('/api/parts', { partNumber: 'AFTER-BACKUP', name: 'Created after backup', unit: 'PCS' });
    expect(extra.status).toBe(201);
    expect((await admin.post(`/api/backups/${name}/restore`, { confirm: 'wrong' })).status).toBe(400);
    const r = await admin.post(`/api/backups/${name}/restore`, { confirm: name });
    expect(r.status).toBe(200);
    expect(await prisma.part.findUnique({ where: { partNumber: 'AFTER-BACKUP' } })).toBeNull();
    const list = (await admin.get('/api/backups')).body.map((x: { name: string }) => x.name);
    expect(list).toContain(r.body.safetyBackup);
    // the app keeps working after the restore
    expect((await admin.get('/api/parts?q=bearing')).status).toBe(200);
  });
});

describe('MAN trucks from the type plates', () => {
  it('each truck is a machine with its VIN, type and a copy of the DT catalogue; never duplicated', async () => {
    const dt = await prisma.equipment.findUniqueOrThrow({ where: { code: 'DT-MAN-TG' }, include: { assemblies: { include: { _count: { select: { usages: true } } } } } });
    const dtUsages = dt.assemblies.reduce((a, x) => a + x._count.usages, 0);
    const trucks = await prisma.equipment.findMany({ where: { copiedFromId: dt.id }, orderBy: { code: 'asc' }, include: { assemblies: { include: { _count: { select: { usages: true } } } } } });
    expect(trucks.map((t) => [t.code, t.serialNumber, t.model])).toEqual([
      ['MAN-39W0535', 'WMA39WZZ4CM599234', 'MAN TGS 41.400 8X4 BB-WW'],
      ['MAN-HW33059', 'WMAHW3ZZ79M540622', 'MAN TGA 41.360 8X4 BB-WW'],
    ]);
    for (const t of trucks) {
      expect(t.manufacturerId).toBe(dt.manufacturerId);
      expect(t.assemblies.length).toBe(dt.assemblies.length);
      expect(t.assemblies.reduce((a, x) => a + x._count.usages, 0)).toBe(dtUsages);
      expect(t.notes).toMatch(/model year (2012|2009)/);
      expect(t.notes).toMatch(/type-plate-WMA/);
    }
    // a truck can be found by its VIN in Machines and its parts carry the truck on a request
    const r = await admin.get(`/api/equipment/${trucks[0].id}`);
    expect(r.status).toBe(200);
    expect(r.body.serialNumber).toBe('WMA39WZZ4CM599234');
    expect((await importFleet(null)).status).toBe('ALREADY_IMPORTED');
    expect(await prisma.equipment.count({ where: { copiedFromId: dt.id } })).toBe(2);
  });
});

describe('Which catalogue parts fit which truck', () => {
  const tga = { vehicleSeries: 'TGA', typeCode: 'HW3', engine: null };
  const tgs = { vehicleSeries: 'TGS', typeCode: '39W', engine: null };
  it('reads the "Suitable for" text: series, MAN type codes, engines, universal', () => {
    expect(vehicleFit('TGA/TGS/TGX', tga).fit).toBe('FITS');
    expect(vehicleFit('TGA', tgs).fit).toBe('OTHER_MODEL');
    expect(vehicleFit('TGS/TGX', tga).fit).toBe('OTHER_MODEL');
    expect(vehicleFit('TGUTGM, TGA/TGS/TGX', tgs).fit).toBe('FITS'); // OCR "TGU" = "TGL/"
    expect(vehicleFit('TGA (H76)', tga).fit).toBe('OTHER_MODEL'); // only type code H76
    expect(vehicleFit('TGA (HW3)', tga).fit).toBe('FITS');
    expect(vehicleFit('TGA (H55), TGS (70S), TGX', tgs).fit).toBe('OTHER_MODEL');
    expect(vehicleFit('TGM (N48), TGA/TGS/TGX', tga).fit).toBe('FITS');
    expect(vehicleFit('TGL D 0834', tga).fit).toBe('OTHER_MODEL');
    expect(vehicleFit('Universal', tga).fit).toBe('FITS');
    expect(vehicleFit('', tga).fit).toBe('UNKNOWN');
    expect(vehicleFit('D 2866, D 2876', tga).fit).toBe('CHECK_ENGINE');
    expect(vehicleFit('D 2066/2676, D 2840/2866', { ...tga, engine: 'D 2066 LF' }).fit).toBe('FITS');
    expect(vehicleFit('D 2066/2676, D 2840/2866', { ...tga, engine: 'D2676' }).fit).toBe('FITS');
    expect(vehicleFit('D 2866, D 2876', { ...tga, engine: 'D 2066 LF' }).fit).toBe('OTHER_MODEL');
  });

  it('the truck pages mark every part; the catalogue page does not', async () => {
    const counts: Record<string, Record<string, number>> = {};
    for (const code of ['MAN-HW33059', 'MAN-39W0535']) {
      const t = await prisma.equipment.findUniqueOrThrow({ where: { code } });
      const r = await admin.get(`/api/equipment/${t.id}`);
      const usages = r.body.assemblies.flatMap((a: { usages: { fit: string; suitable: string | null }[] }) => a.usages);
      expect(usages.every((u: { fit: string }) => ['FITS', 'CHECK_ENGINE', 'OTHER_MODEL', 'UNKNOWN'].includes(u.fit))).toBe(true);
      expect(usages.filter((u: { suitable: string | null }) => u.suitable === null).length).toBe(0); // every line found its catalogue text
      expect(t.engine).toBe('D 2066 LF'); // given by the owner
      counts[t.vehicleSeries!] = r.body.fitCount;
    }
    expect(counts.TGA.CHECK_ENGINE).toBeUndefined(); // with the engine set, engine-only parts are sorted too
    console.log('Fit per truck:', counts);
    expect(counts.TGA.FITS).toBeGreaterThan(1000);
    expect(counts.TGS.OTHER_MODEL).toBeGreaterThan(counts.TGA.OTHER_MODEL); // many parts are TGA-only
    const dt = await prisma.equipment.findUniqueOrThrow({ where: { code: 'DT-MAN-TG' } });
    expect((await admin.get(`/api/equipment/${dt.id}`)).body.fitCount).toBeUndefined();
    // the engine sorts the engine-specific parts
    const tgaTruck = await prisma.equipment.findUniqueOrThrow({ where: { code: 'MAN-HW33059' } });
    expect((await admin.patch(`/api/equipment/${tgaTruck.id}`, { engine: 'D 2066 LF' })).status).toBe(200);
    const after = (await admin.get(`/api/equipment/${tgaTruck.id}`)).body.fitCount;
    expect(after.CHECK_ENGINE).toBeUndefined();
    expect((await admin.patch(`/api/equipment/${tgaTruck.id}`, { engine: null })).status).toBe(200);
    expect(await prisma.equipment.findUniqueOrThrow({ where: { id: tgaTruck.id } })).toMatchObject({ vehicleSeries: 'TGA', typeCode: 'HW3', engine: null }); // other fields kept
    expect((await admin.get(`/api/equipment/${tgaTruck.id}`)).body.fitCount.CHECK_ENGINE).toBeGreaterThan(0);
    await admin.patch(`/api/equipment/${tgaTruck.id}`, { engine: 'D 2066 LF' });
    expect((await admin.patch(`/api/equipment/${tgaTruck.id}`, { vehicleSeries: 'XYZ' })).status).toBe(400);
  });
});

describe('SANY mixer truck chassis parts book', () => {
  it('every table line of the book is in the app with position, part number, wording and quantity', async () => {
    const cat = JSON.parse(fs.readFileSync(path.join(env.sourceDir, 'extracted', SANY_DIR, 'catalogue.json'), 'utf8'));
    expect(cat.items.length).toBe(2394);
    expect(cat.assemblies.length).toBe(191);
    const eq = await prisma.equipment.findUniqueOrThrow({ where: { code: 'SANY-22DP0131010170' }, include: { manufacturer: true, assemblies: { include: { images: true } } } });
    expect(eq).toMatchObject({ serialNumber: '22DP0131010170', model: 'SYM1310T-412C8RS1T5 (chassis) + SY412C-8/ST (upper structure)' });
    expect(eq.manufacturer?.name).toBe('SANY');
    const chassis = eq.assemblies.filter((a) => !a.name.startsWith('Upper structure ')); // the upper-structure book adds its own sections
    expect(chassis.length).toBe(191);
    expect(chassis.reduce((n, a) => n + a.images.length, 0)).toBe(266);
    const usages = await prisma.partUsage.findMany({ where: { assembly: { equipmentId: eq.id, NOT: { name: { startsWith: 'Upper structure ' } } } }, include: { part: true, sourceRecord: true }, orderBy: { sortOrder: 'asc' } });
    expect(usages.length).toBe(2394);
    for (const [i, it] of cat.items.entries()) {
      const u = usages[i];
      expect([u.sourceRecord?.sourceRef, u.part.partNumber, u.position, u.nameInSource, u.installedRaw]).toEqual([it.source_ref, it.part_no, it.index, it.description, it.qty]);
    }
    // sub-assemblies point at their own section; the section is linked to the assembly's part number
    const see = usages.filter((u) => u.issues.some((x) => x.startsWith('see:')));
    expect(see.length).toBe(cat.items.filter((i: { see_page: string | null }) => i.see_page).length);
    const names = new Set(eq.assemblies.map((a) => a.name));
    expect(see.every((u) => names.has(u.issues.find((x) => x.startsWith('see:'))!.slice(4)))).toBe(true);
    const cab = eq.assemblies.find((a) => a.name === '2-8 · 130901000570B Cab Assembly')!;
    expect((await prisma.part.findUniqueOrThrow({ where: { id: cab.assemblyPartId! } })).partNumber).toBe('130901000570B');
    // the leaf spring printed twice in the book is two sections
    expect(eq.assemblies.filter((a) => a.name.includes('131699000084A')).map((a) => a.name.split(' ·')[0])).toEqual(['17-6', '17-10']);
    // searchable by SANY number; the PDFs are unchanged and a second import does nothing
    expect((await admin.get('/api/parts?q=12065815')).body.items[0].partNumber).toBe('12065815');
    for (const s of cat.meta.sources) expect(sha256(fs.readFileSync(path.join(env.sourceDir, s.file)))).toBe(s.sha256);
    expect((await importSanyCatalogue(null)).status).toBe('ALREADY_IMPORTED');
    expect(await prisma.equipment.count({ where: { code: { startsWith: 'SANY-22DP0131010170' } } })).toBe(1);
    // the engine can be recorded on a SANY truck; its book is made for that truck, so parts are not re-sorted by model
    expect((await admin.patch(`/api/equipment/${eq.id}`, { engine: 'TEST ENGINE' })).status).toBe(200);
    const page = (await admin.get(`/api/equipment/${eq.id}`)).body;
    expect(page.engine).toBe('TEST ENGINE');
    expect(page.fitCount).toBeUndefined();
    expect(page.assemblies[0].usages[0].fit).toBeUndefined();
    await admin.patch(`/api/equipment/${eq.id}`, { engine: null });
  });
});

describe('SANY concrete pump truck parts book', () => {
  it('every line with position, part number, wording, colour remark and quantity; colour variants are alternatives', async () => {
    const cat = JSON.parse(fs.readFileSync(path.join(env.sourceDir, 'extracted', SANY_PUMP_DIR, 'catalogue.json'), 'utf8'));
    expect([cat.items.length, cat.assemblies.length]).toEqual([3670, 223]);
    const eq = await prisma.equipment.findUniqueOrThrow({ where: { code: 'SANY-BC5371CC1593' }, include: { assemblies: { include: { images: true } } } });
    expect(eq).toMatchObject({ serialNumber: 'BC5371CC1593', model: 'SYG5371THB 470C-10', name: 'SANY SYG5371THB 470C-10 concrete pump truck (Equipment No. BC5371CC1593)' });
    expect(eq.assemblies.length).toBe(223);
    expect(eq.assemblies.reduce((n, a) => n + a.images.length, 0)).toBe(340);
    const usages = await prisma.partUsage.findMany({ where: { assembly: { equipmentId: eq.id } }, include: { part: true, sourceRecord: true }, orderBy: { sortOrder: 'asc' } });
    expect(usages.length).toBe(3670);
    for (const [i, it] of cat.items.entries()) {
      const u = usages[i];
      expect([u.sourceRecord?.sourceRef, u.part.partNumber, u.position, u.nameInSource, u.installedRaw]).toEqual([it.source_ref, it.part_no, it.index, it.description, it.qty || null]);
      expect(u.issues.includes(`remark:${it.remark}`)).toBe(!!it.remark);
      expect(u.issues.includes('alternative_for_position')).toBe(it.flags.includes('VARIANT_OF_ROW_ABOVE'));
    }
    // e.g. the oil tube A820207010071 (Sany yellow) and its colour variants GC (yellow green) and WD (pure white) at the same position
    const tube = usages.filter((u) => u.part.partNumber.startsWith('A820207010071') && u.position === '21');
    expect(tube.slice(0, 3).map((u) => [u.part.partNumber, u.issues.find((x) => x.startsWith('remark:'))])).toEqual([
      ['A820207010071', 'remark:Sany yellow'], ['A820207010071GC', 'remark:Yellow green'], ['A820207010071WD', 'remark:Pure white'],
    ]);
    // parts printed in both SANY books are one part, linked to both trucks
    const mixer = await prisma.equipment.findUniqueOrThrow({ where: { code: 'SANY-22DP0131010170' } });
    const shared = await prisma.part.count({ where: { AND: [{ usages: { some: { assembly: { equipmentId: eq.id } } } }, { usages: { some: { assembly: { equipmentId: mixer.id } } } }] } });
    expect(shared).toBeGreaterThan(0);
    for (const s of cat.meta.sources) expect(sha256(fs.readFileSync(path.join(env.sourceDir, s.file)))).toBe(s.sha256);
    expect((await importSanyCatalogue(null, SANY_PUMP_DIR)).status).toBe('ALREADY_IMPORTED');
  });
});

describe('SANY SY5295THB 38 concrete pump truck parts book', () => {
  it('every line with position, part number, wording, colour remark and quantity; variants continuing from the previous page keep their position', async () => {
    const dir = 'sany-BC5282BK5323';
    const cat = JSON.parse(fs.readFileSync(path.join(env.sourceDir, 'extracted', dir, 'catalogue.json'), 'utf8'));
    expect([cat.items.length, cat.assemblies.length]).toEqual([3553, 195]);
    expect(cat.meta.sources.length).toBe(11);
    const eq = await prisma.equipment.findUniqueOrThrow({ where: { code: 'SANY-BC5282BK5323' }, include: { assemblies: { include: { images: true } } } });
    expect(eq).toMatchObject({ serialNumber: 'BC5282BK5323', model: 'SY5295THB 38', name: 'SANY SY5295THB 38 concrete pump truck (Equipment No. BC5282BK5323)' });
    expect(eq.assemblies.length).toBe(195);
    expect(eq.assemblies.reduce((n, a) => n + a.images.length, 0)).toBe(250);
    const usages = await prisma.partUsage.findMany({ where: { assembly: { equipmentId: eq.id } }, include: { part: true, sourceRecord: true }, orderBy: { sortOrder: 'asc' } });
    expect(usages.length).toBe(3553);
    for (const [i, it] of cat.items.entries()) {
      const u = usages[i];
      expect([u.sourceRecord?.sourceRef, u.part.partNumber, u.position, u.nameInSource, u.installedRaw]).toEqual([it.source_ref, it.part_no, it.index, it.description, it.qty || null]);
      expect(u.issues.includes('alternative_for_position')).toBe(it.flags.includes('VARIANT_OF_ROW_ABOVE'));
    }
    // book page 3-19 (PDF p69) starts with colour variants of the oil tube at position 34 on the page before
    const first = usages.find((u) => u.sourceRecord?.sourceRef === 'SANY p69 L1')!;
    expect([first.part.partNumber, first.position, first.issues]).toEqual(['A820207010071BC', '34', ['remark:Light blue', 'alternative_for_position']]);
    expect(cat.items.filter((i: { flags: string[] }) => i.flags.includes('QTY_NOT_NUMBER'))).toEqual([]);
    for (const s of cat.meta.sources) expect(sha256(fs.readFileSync(path.join(env.sourceDir, s.file)))).toBe(s.sha256);
    expect((await importSanyCatalogue(null, dir)).status).toBe('ALREADY_IMPORTED');
  });
});

describe('SANY mixer truck upper-structure parts book', () => {
  it('is added to the same mixer truck as the chassis book, every line in book order after the chassis', async () => {
    const cat = JSON.parse(fs.readFileSync(path.join(env.sourceDir, 'extracted', SANY_UPPER_DIR, 'catalogue.json'), 'utf8'));
    expect([cat.items.length, cat.assemblies.length]).toEqual([747, 84]);
    expect(await prisma.equipment.count({ where: { serialNumber: 'HNGJ1241009906' } })).toBe(0); // no separate machine
    const eq = await prisma.equipment.findUniqueOrThrow({ where: { code: 'SANY-22DP0131010170' }, include: { assemblies: { orderBy: { sortOrder: 'asc' }, include: { images: true } } } });
    expect(eq.serialNumber).toBe('22DP0131010170');
    expect(eq.model).toBe('SYM1310T-412C8RS1T5 (chassis) + SY412C-8/ST (upper structure)');
    expect(eq.notes).toContain('HNGJ1241009906');
    const upper = eq.assemblies.filter((a) => a.name.startsWith('Upper structure '));
    expect(upper.length).toBe(84);
    expect(upper[0].name).toBe('Upper structure 1-2 · GJB100000390 mixer truck parts');
    expect(eq.assemblies.slice(-84).map((a) => a.id)).toEqual(upper.map((a) => a.id)); // listed after the chassis sections
    expect(upper.reduce((n, a) => n + a.images.length, 0)).toBe(89);
    const usages = await prisma.partUsage.findMany({ where: { assemblyId: { in: upper.map((a) => a.id) } }, include: { part: true, sourceRecord: true }, orderBy: { sortOrder: 'asc' } });
    expect(usages.length).toBe(747);
    for (const [i, it] of cat.items.entries()) {
      expect([usages[i].sourceRecord?.sourceRef, usages[i].part.partNumber, usages[i].position, usages[i].nameInSource, usages[i].installedRaw]).toEqual([it.source_ref, it.part_no, it.index, it.description, it.qty]);
    }
    // a part the book prints without a description gets a clear name and a review flag
    const dash = usages.find((u) => u.nameInSource === '-')!;
    expect(dash.part.name === `SANY PART ${dash.part.partNumber}` ? dash.part.reviewFlags : ['NO_DESCRIPTION_IN_SOURCE']).toContain('NO_DESCRIPTION_IN_SOURCE');
    expect(await prisma.auditLog.count({ where: { action: 'EQUIPMENT_EDITED', docNumber: 'SANY-22DP0131010170', userId: null } })).toBe(1);
    expect((await importSanyCatalogue(null, SANY_UPPER_DIR)).status).toBe('ALREADY_IMPORTED');
  });
});

describe('DT Spare Parts online catalogue for Mercedes-Benz Actros, Antos, Arocs, Atron, Axor', () => {
  const dir = path.join(env.sourceDir, 'extracted', DT_ACTROS_DIR);
  const cat = JSON.parse(fs.readFileSync(path.join(dir, 'catalogue.json'), 'utf8'));
  type It = { source_ref: string; dt: string; page: number; section: string; en: string; suitable: string; photo?: string; flags: string[]; replaces: { maker: string; number: string; in_text: boolean }[] };

  it('has an item for every DT link box on the catalogue pages, read from the original files', () => {
    for (const s of cat.meta.sources) expect(sha256(fs.readFileSync(path.join(env.sourceDir, s.file)))).toBe(s.sha256);
    const read = (f: string) => { const t = fs.readFileSync(path.join(env.sourceDir, 'original', DT_ACTROS_DIR, f), 'utf8'); return JSON.parse(t.slice(t.indexOf('{'), t.lastIndexOf('}') + 1)); };
    const pager = read('pager.js').pages;
    const text = new Map<number, string>(read('searchtext.js').pages.page.map((p: { '@ID': string; '#text': string }) => [Number(p['@ID']), p['#text']]));
    const expected: string[] = [];
    for (const [k, pg] of Object.entries(pager) as [string, { links?: { url?: string; rect: number[] }[] }][]) {
      const t = text.get(Number(k)) ?? '';
      if (!/^(Suitable for Description|DT ?No\. Replaces)/.test(t) || Number(k) < cat.sections[0].first_page) continue;
      const links = (pg.links ?? []).filter((l) => /dtpi\.de\/(\?id=)?\d\.\d{5}[A-Z]{0,2}$/.test(l.url ?? '')).sort((a, b) => a.rect[3] - b.rect[3]);
      links.forEach((l, i) => expected.push(`${cat.meta.prefix} p${k} #${i + 1} ${l.url!.replace(/^.*dtpi\.de\/(\?id=)?/, '')}`));
    }
    expect(cat.items.map((i: It) => `${i.source_ref} ${i.dt}`).sort()).toEqual(expected.sort());
    expect(cat.quality.page_errors).toEqual([]);
  });

  it('imports every item as a part line of one machine, with section, Mercedes-Benz numbers, suitable-for text and provenance', async () => {
    const eq = await prisma.equipment.findUniqueOrThrow({ where: { code: 'DT-MB-ACTROS' }, include: { manufacturer: true } });
    expect(eq.manufacturer?.name).toBe('Mercedes-Benz');
    expect(await prisma.sourceRecord.count({ where: { sourceRef: { startsWith: `${cat.meta.prefix} ` } } })).toBe(cat.items.length);
    const usages = await prisma.partUsage.findMany({ where: { sourceRecord: { sourceRef: { startsWith: `${cat.meta.prefix} ` } } }, include: { sourceRecord: true, assembly: true, part: { include: { aliases: true } } } });
    const byRef = new Map(usages.map((u) => [u.sourceRecord!.sourceRef, u]));
    const sectionName = new Map(cat.sections.map((s: { code: string; title: string }) => [`${s.code} ${s.title}`, `${s.code} - ${s.title}`]));
    expect(cat.sections.every((s: { code: string | null }) => s.code)).toBe(true);
    for (const it of cat.items as It[]) {
      const u = byRef.get(it.source_ref)!;
      expect(u.part.partNumber).toBe(it.dt);
      expect(u.assembly.equipmentId).toBe(eq.id);
      expect(u.assembly.name).toBe(sectionName.get(it.section));
      expect(u.nameInSource).toBe(it.en);
      if (it.suitable) expect(u.issues).toContain(`suitable:${it.suitable}`);
      const aliases = u.part.aliases.map((a) => a.alias);
      for (const r of it.replaces) expect(aliases).toContain(r.number);
    }
    expect(await prisma.assembly.count({ where: { equipmentId: eq.id } })).toBe(cat.sections.length);
  });

  it('the text read from the page images is confirmed by the catalogue text', () => {
    const items = cat.items as It[];
    expect(items.filter((i) => i.en).length).toBe(items.length);
    expect(items.filter((i) => i.flags.includes('NAME_NOT_CONFIRMED_BY_TEXT')).length / items.length).toBeLessThan(0.02);
    const refs = items.flatMap((i) => i.replaces);
    expect(refs.filter((r) => r.in_text).length / refs.length).toBeGreaterThan(0.98);
  });

  it('finds a part by its Mercedes-Benz number with or without spaces, with its photo', async () => {
    const it = (cat.items as It[]).find((i) => i.photo && i.replaces.some((r) => r.maker === 'Mercedes-Benz' && /^\d{3} \d{3} \d{4}$/.test(r.number)))!;
    const mb = it.replaces.find((r) => r.maker === 'Mercedes-Benz')!.number;
    for (const q of [mb, mb.replace(/\s/g, ''), `A${mb.replace(/\s/g, '')}`]) {
      const r = await admin.get(`/api/parts?q=${encodeURIComponent(q)}&pageSize=10`);
      expect(r.body.items.map((p: { partNumber: string }) => p.partNumber)).toContain(it.dt);
    }
    const part = await prisma.part.findUniqueOrThrow({ where: { partNumber: it.dt }, include: { images: true } });
    expect(part.images.some((i) => i.isPrimary && i.kind === 'PHOTO')).toBe(true);
    expect(part.notes).toContain('not for invoices');
  });

  it('is imported once', async () => {
    expect((await importDtFlipbook(null)).status).toBe('ALREADY_IMPORTED');
    expect(await prisma.equipment.count({ where: { code: 'DT-MB-ACTROS' } })).toBe(1);
  });
});

describe('DT Spare Parts online catalogues for Volvo, DAF, Scania, Renault Trucks, Iveco Daily', () => {
  type It = { source_ref: string; dt: string; section: string; en: string; suitable: string; photo?: string; flags: string[]; replaces: { maker: string; number: string; in_text: boolean }[] };
  const books = Object.keys(DT_FLIPBOOKS).filter((d) => d !== DT_ACTROS_DIR);
  const load = (d: string) => JSON.parse(fs.readFileSync(path.join(env.sourceDir, 'extracted', d, 'catalogue.json'), 'utf8'));
  const read = (d: string, f: string) => { const t = fs.readFileSync(path.join(env.sourceDir, 'original', d, f), 'utf8'); return JSON.parse(t.slice(t.indexOf('{'), t.lastIndexOf('}') + 1)); };

  it('every book is extracted from its original files, with an item for every DT link box on its catalogue pages', () => {
    expect(books.length).toBe(5);
    for (const d of books) {
      const cat = load(d);
      for (const s of cat.meta.sources) expect(sha256(fs.readFileSync(path.join(env.sourceDir, s.file)))).toBe(s.sha256);
      const pager = read(d, 'pager.js').pages;
      const text = new Map<number, string>(read(d, 'searchtext.js').pages.page.map((p: { '@ID': string; '#text': string }) => [Number(p['@ID']), p['#text']]));
      const expected: string[] = [];
      for (const [k, pg] of Object.entries(pager) as [string, { links?: { url?: string; rect: number[] }[] }][]) {
        if (!/^(Suitable for Description|DT ?No\. Replaces)/.test(text.get(Number(k)) ?? '') || Number(k) < cat.sections[0].first_page) continue;
        const links = (pg.links ?? []).filter((l) => /dtpi\.de\/(\?id=)?\d\.\d{5}[A-Z]{0,2}$/.test(l.url ?? '')).sort((a, b) => a.rect[3] - b.rect[3])
          .filter((l, i, a) => !a.slice(0, i).some((o) => Math.abs(o.rect[2] - l.rect[2]) < 1 && Math.abs(o.rect[3] - l.rect[3]) < 1)); // a box listed twice
        links.forEach((l, i) => expected.push(`${cat.meta.prefix} p${k} #${i + 1}`));
      }
      expect(cat.items.map((i: It) => i.source_ref).sort(), d).toEqual(expected.sort());
      const linked = new Set(Object.values(pager).flatMap((pg) => ((pg as { links?: { url?: string }[] }).links ?? []).map((l) => (l.url ?? '').replace(/^.*dtpi\.de\/(\?id=)?/, ''))));
      for (const i of cat.items as (It & { link_dt?: string })[]) expect(linked.has(i.dt) || !!i.link_dt, i.source_ref).toBe(true); // DT number from the link, or from the text where the link is wrong
      expect(cat.items.length, d).toBeGreaterThan(500);
      expect(cat.quality.page_errors, d).toEqual([]);
      const items = cat.items as It[];
      expect(items.filter((i) => i.en).length / items.length, d).toBeGreaterThan(0.99);
      const refs = items.flatMap((i) => i.replaces);
      expect(refs.filter((r) => r.in_text).length / refs.length, d).toBeGreaterThan(0.97);
    }
  });

  it('each book is one machine of its make; every item is a part line with section, reference numbers as search names and provenance; imported once', async () => {
    for (const d of books) {
      const cat = load(d);
      const eq = await prisma.equipment.findUniqueOrThrow({ where: { code: DT_FLIPBOOKS[d].code }, include: { manufacturer: true } });
      expect(eq.manufacturer?.name).toBe(cat.meta.vehicle_maker);
      const usages = await prisma.partUsage.findMany({ where: { sourceRecord: { sourceRef: { startsWith: `${cat.meta.prefix} ` } } }, include: { sourceRecord: true, assembly: true, part: { include: { aliases: true } } } });
      expect(usages.length, d).toBe(cat.items.length);
      const byRef = new Map(usages.map((u) => [u.sourceRecord!.sourceRef, u]));
      for (const it of cat.items as It[]) {
        const u = byRef.get(it.source_ref)!;
        expect(u.part.partNumber).toBe(it.dt);
        expect(u.assembly.equipmentId).toBe(eq.id);
        expect(u.nameInSource).toBe(it.en);
        const aliases = u.part.aliases.map((a) => a.alias);
        for (const r of it.replaces) expect(aliases).toContain(r.number);
      }
      expect(await prisma.assembly.count({ where: { equipmentId: eq.id } })).toBe(cat.sections.length);
      expect((await importDtFlipbook(null, d)).status).toBe('ALREADY_IMPORTED');
    }
  });
});

describe('Source file check', () => {
  it('a text source file checked out with Windows line endings still matches its SHA-256; another file does not', () => {
    const file = path.join(env.sourceDir, 'original', DT_ACTROS_DIR, 'pages.json');
    const lf = fs.readFileSync(file);
    const crlf = Buffer.from(lf.toString('latin1').replace(/\n/g, '\r\n'), 'latin1');
    expect(sha256(crlf)).not.toBe(sha256(lf));
    expect(sameSource(crlf, sha256(lf))).toBe(true);
    expect(sameSource(lf, sha256(lf))).toBe(true);
    expect(sameSource(Buffer.concat([crlf, Buffer.from('x')]), sha256(lf))).toBe(false);
  });
});

describe('Vehicles without a catalogue', () => {
  it('the Great Wall Wingle is a machine with its VIN (check digit verified), added once', async () => {
    expect(vinCheckDigitOk('LGWDB317XGB600958')).toBe(true);
    expect(vinCheckDigitOk('LGWDB3171GB600958')).toBe(false);
    const e = await prisma.equipment.findFirstOrThrow({ where: { serialNumber: 'LGWDB317XGB600958' }, include: { manufacturer: true } });
    expect(e.manufacturer?.name).toBe('Great Wall Motor');
    expect(e.name).toContain('Wingle 6');
    expect(e.model).toBe('Wingle 6 (2016)');
    expect(await importVehicles(null)).toMatchObject({ status: 'ALREADY_IMPORTED', added: [] });
    expect(await prisma.equipment.count({ where: { serialNumber: 'LGWDB317XGB600958' } })).toBe(1);
  });
});

describe('INGCO tools', () => {
  it('every product of the price list and the catalogues is a part, with name, specification, price note and picture', async () => {
    const cat = JSON.parse(fs.readFileSync(path.join(env.sourceDir, 'extracted', INGCO_DIR, 'catalogue.json'), 'utf8'));
    const rows = cat.products.flatMap((p: { price_list_rows: unknown[] }) => p.price_list_rows);
    const webJson = JSON.parse(fs.readFileSync(path.join(env.sourceDir, 'extracted', INGCO_DIR, 'web.json'), 'utf8'));
    const web = new Map<string, { site: string; name: string; name_language: string; key_data: string[]; sha256: string }>(webJson.products.map((w: { ref: string }) => [w.ref, w]));
    expect(sha256(fs.readFileSync(path.join(env.sourceDir, webJson.source.file)))).toBe(webJson.source.sha256);
    expect(rows.length).toBe(484); // S.No. 1-484 of the price list
    const allParts = await prisma.part.findMany({ where: { manufacturer: { name: 'INGCO' } }, include: { category: true, images: true, aliases: true } });
    const catRefs = new Set(cat.products.map((p: { ref: string }) => p.ref));
    const parts = allParts.filter((p) => catRefs.has(p.partNumber));
    expect(parts.length).toBe(cat.products.length);
    const byNo = new Map(parts.map((p) => [p.partNumber, p]));
    for (const p of cat.products) {
      const part = byNo.get(p.ref)!;
      expect(part.category?.name).toBe(p.category);
      const r = p.price_list_rows[0];
      if (r) {
        expect(part.specification).toBe(r.desc || null);
        expect(part.notes).toContain(`list price ${r.price} — currency not stated`);
      }
      const w = web.get(p.ref);
      expect(part.images.length).toBe(r?.picture || p.catalogue_picture || w ? 1 : 0); // price-list picture, else catalogue picture, else website picture
      if (p.catalogue_picture) expect(part.images[0].sourceRef).toBe(`${p.catalogue_picture.source_ref} (picture cut from the page)`);
      if (w) {
        expect(part.images[0].caption).toBe('INGCO website picture');
        expect(part.images[0].sha256).toBe(w.sha256);
        expect(part.specification).toBe(r?.desc || (w.key_data.length ? w.key_data.join('; ') : null)); // only filled when empty
        expect(part.notes).toContain(`INGCO website (${w.site}): ${w.name}`);
        if (w.name_language === 'English') expect(part.aliases.map((a) => a.alias)).toContain(w.name.trim());
      }
      if (p.catalogo?.ean) expect(part.aliases.map((a) => a.alias)).toContain(p.catalogo.ean);
      if (!r && !p.catalogo?.title_es && !p.katalog_id?.title_id) expect(part.reviewFlags).toContain('NO_NAME_IN_SOURCE');
    }
    // e.g. price-list row 1
    const drill = byNo.get('CDLI205062')!;
    expect(drill.name).toBe('COMPACT BRUSHLESS CORDLESS DRILL');
    expect(drill.category?.name).toBe('Tools - Power tools');
    expect(drill.notes).toContain('list price 6150');
    // tools are not machines; search finds them by model number and Spanish name
    expect(await prisma.equipment.count({ where: { manufacturer: { name: 'INGCO' } } })).toBe(0);
    expect((await admin.get('/api/parts?q=CDLI205062')).body.items[0].partNumber).toBe('CDLI205062');
    for (const s of cat.meta.sources) expect(sha256(fs.readFileSync(path.join(env.sourceDir, s.file)))).toBe(s.sha256);
    expect(parts.filter((p) => p.images.length).length).toBe(791 + web.size); // 483 price list + 308 catalogue + website pictures
    expect(web.size).toBeGreaterThan(200);
    expect(await importIngcoCatalogue(null)).toMatchObject({ status: 'ALREADY_IMPORTED', counts: {} }); // nothing added twice
  });

  it('every product of the INGCO Lebanon website that is in no price list or catalogue is an INGCO part with name, category, key data and picture', async () => {
    const lb = JSON.parse(fs.readFileSync(path.join(env.sourceDir, 'extracted', INGCO_DIR, 'web-lb.json'), 'utf8'));
    expect(lb.products.length).toBeGreaterThan(600);
    const parts = new Map((await prisma.part.findMany({ where: { partNumber: { in: lb.products.map((w: { ref: string }) => w.ref) } }, include: { category: true, images: true, aliases: true, manufacturer: true } })).map((p) => [p.partNumber, p]));
    for (const w of lb.products) {
      const p = parts.get(w.ref)!;
      expect(p, w.ref).toBeTruthy();
      expect(p.aliases.map((a) => a.alias)).toContain(w.name.trim());
      if (p.manufacturer?.name !== 'INGCO') continue; // a part number already in the app is only linked
      expect(p.category?.name).toBe(w.category);
      expect(p.specification).toBe(w.key_data.join('; ') || null);
      if (w.file) {
        expect(p.images.length).toBe(1);
        expect(p.images[0].sha256).toBe(w.sha256);
      }
    }
    const r = await admin.get(`/api/parts?q=${encodeURIComponent(lb.products[0].ref)}`);
    expect(r.body.items[0].partNumber).toBe(lb.products[0].ref);
  });
});

describe('Quick start-up check', () => {
  it('skips the import only while the source files and importers are unchanged', async () => {
    const { startupFingerprint, importUpToDate, saveFingerprint } = await import('../src/import/startupCheck.js');
    const fp = await startupFingerprint();
    expect(await startupFingerprint()).toBe(fp);
    expect(fp).toMatch(/^startup:[0-9a-f]{64}$/);
    await saveFingerprint(fp);
    await saveFingerprint(fp); // saved once, never duplicated
    expect(await prisma.sourceFile.count({ where: { sha256: fp } })).toBe(1);
    expect(await importUpToDate(fp)).toBe(true);
    expect(await importUpToDate('startup:other')).toBe(false);
    // the start-up marks are not listed as source files
    const status = await admin.get('/api/imports/source/status').expect(200);
    expect(status.body.some((f: { kind: string }) => f.kind === 'STARTUP_CHECK')).toBe(false);

    // any added or changed file gives a new fingerprint
    const tmp = fs.mkdtempSync(path.join(env.storageDir, 'fp-'));
    fs.writeFileSync(path.join(tmp, 'a.json'), '{}');
    const a = await startupFingerprint(tmp);
    fs.writeFileSync(path.join(tmp, 'b.json'), '{}');
    const b = await startupFingerprint(tmp);
    fs.writeFileSync(path.join(tmp, 'b.json'), '{"x":1}');
    const c = await startupFingerprint(tmp);
    expect(new Set([a, b, c]).size).toBe(3);
    fs.rmSync(tmp, { recursive: true });
  });
});
