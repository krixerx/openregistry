// The core's shared definitions (cib7/src/main/resources/schemas/core-v1.json)
// as the sidecar uses them: inlined into a form schema and compiled with the
// same Ajv dialect as the manifest loader. The date and time rules (platform
// API 3.2) must refuse here what the engine refuses, so an agent's call fails
// before it reaches the engine.

import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import Ajv2020 from 'ajv/dist/2020.js';
import addFormats from 'ajv-formats';
import { describe, expect, it } from 'vitest';
import { inlineCoreRefs } from './manifest';

type Schema = Record<string, unknown>;

const core = JSON.parse(
  readFileSync(join(__dirname, '../../../cib7/src/main/resources/schemas/core-v1.json'), 'utf8'),
) as Schema;
const ajv = new Ajv2020({ allErrors: true, strict: false });
addFormats(ajv);

function validator(def: string) {
  const schema = inlineCoreRefs(
    {
      type: 'object',
      properties: { value: { $ref: `${String(core.$id)}#/$defs/${def}` } },
    },
    core,
  ) as Schema;
  const validate = ajv.compile(schema);
  return (value: unknown) => validate({ value });
}

describe('core date and time definitions', () => {
  it('isoDate accepts only real calendar dates', () => {
    const date = validator('isoDate');
    for (const ok of ['2026-12-07', '2024-02-29', '2026-04-30', '1999-12-31']) {
      expect(date(ok), ok).toBe(true);
    }
    for (const bad of [
      '',
      '2026-02-30',
      '2026-04-31',
      '2026-13-01',
      '2026-12-7',
      '07/12/2026',
      '2026-12-07T08:30',
      20261207,
    ]) {
      expect(date(bad), String(bad)).toBe(false);
    }
  });

  it('isoDateOrEmpty adds the empty string only', () => {
    const date = validator('isoDateOrEmpty');
    expect(date('')).toBe(true);
    expect(date('2026-12-07')).toBe(true);
    expect(date(' ')).toBe(false);
    expect(date('2026-02-30')).toBe(false);
  });

  it('time24 accepts HH:MM from 00:00 to 23:59', () => {
    const time = validator('time24');
    for (const ok of ['00:00', '08:30', '23:59']) expect(time(ok), ok).toBe(true);
    for (const bad of ['', '24:00', '8:30', '08:60', '08:30:00', '0830']) {
      expect(time(bad), bad).toBe(false);
    }
    const orEmpty = validator('time24OrEmpty');
    expect(orEmpty('')).toBe(true);
    expect(orEmpty('23:05')).toBe(true);
    expect(orEmpty('25:00')).toBe(false);
  });
});
