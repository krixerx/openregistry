/**
 * Decides which quality.yml jobs a change runs, from the filters in paths.json,
 * and with --check fails when a path a module reads is missing from its filter.
 */
import { execFileSync } from 'node:child_process';
import { appendFileSync, readFileSync } from 'node:fs';
import { dirname, join, posix } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
const DIFF_EVENTS = new Set(['pull_request', 'push']);
const PERSISTENCE_SERVICES = ['postgres', 'postgres-setup', 'keycloak', 'keycloak-config'];

export function loadConfig() {
  return JSON.parse(readFileSync(join(HERE, 'paths.json'), 'utf8'));
}

/** An entry ending in `/` covers everything under it; any entry covers the path it names. */
export function matches(entry, path) {
  const exact = entry.replace(/\/$/, '');
  return path === exact || (entry.endsWith('/') && path.startsWith(entry));
}

/** Every job leg as `{ job, output, leg, name, paths }`; `leg` is null for a job without a matrix. */
export function legs(config) {
  return Object.entries(config.jobs).flatMap(([job, spec]) =>
    spec.legs
      ? Object.entries(spec.legs).map(([leg, paths]) => ({
          job,
          output: spec.output,
          leg,
          name: `${job} (${leg})`,
          paths,
        }))
      : [{ job, output: spec.output, leg: null, name: job, paths: spec.paths }],
  );
}

function outputsFor(config, chosen) {
  const outputs = {};
  for (const [job, spec] of Object.entries(config.jobs)) {
    if (spec.legs) {
      outputs[spec.output] = Object.keys(spec.legs).filter((leg) => chosen(job, leg));
    } else {
      outputs[spec.output] = chosen(job, null);
    }
  }
  return outputs;
}

/**
 * Returns `{ all, rule, outputs, unknown }`. Every leg is selected whenever the
 * changed files cannot be trusted to name everything a check could see.
 */
export function select(config, { event, ref, files, baseError }) {
  const everything = (rule, unknown = []) => ({
    all: true,
    rule,
    outputs: outputsFor(config, () => true),
    unknown,
  });
  if (!DIFF_EVENTS.has(event)) return everything(`event ${event} runs every job`);
  if (ref?.startsWith('refs/tags/')) return everything(`tag ${ref} runs every job`);
  if (baseError) return everything(`changed files unknown: ${baseError}`);

  const workflow = files.find((f) => f.startsWith('.github/'));
  if (workflow) return everything(`${workflow} is under .github/`);

  const all = legs(config);
  const unknown = files.filter(
    (f) => !all.some((l) => l.paths.some((e) => matches(e, f))) && !config.inert.some((e) => matches(e, f)),
  );
  if (unknown.length > 0) return everything(`no filter or inert entry covers ${unknown.join(', ')}`, unknown);

  const hit = (l) => files.some((f) => l.paths.some((e) => matches(e, f)));
  const selected = new Set(all.filter(hit).map((l) => `${l.job}\u0000${l.leg}`));
  return {
    all: false,
    rule: files.length === 0 ? 'no changed files' : 'filters',
    outputs: outputsFor(config, (job, leg) => selected.has(`${job}\u0000${leg}`)),
    unknown: [],
  };
}

function resolveFrom(base, literal) {
  const p = posix.normalize(posix.join(base, literal)).replace(/\/$/, '');
  return p === '.' || p === '' || p.startsWith('../') || p === '..' ? null : p;
}

function collectAll(regex, text, toPath) {
  return [...text.matchAll(regex)].map((m) => toPath(m[1])).filter(Boolean);
}

/** Bind-mount sources of the named services in a compose file, read by indentation (no YAML parser here). */
export function composeSources(text, services) {
  const lines = text.split(/\r?\n/);
  const start = lines.findIndex((l) => /^services:\s*$/.test(l));
  if (start < 0) return [];
  const found = [];
  let current = null;
  let serviceIndent = null;
  for (const line of lines.slice(start + 1)) {
    if (!line.trim() || line.trim().startsWith('#')) continue;
    if (/^\S/.test(line)) break;
    const indent = line.match(/^ */)[0].length;
    serviceIndent ??= indent;
    if (indent === serviceIndent) {
      const name = line.trim().match(/^["']?([\w.-]+)["']?:/);
      current = name && services.includes(name[1]) ? name[1] : null;
      continue;
    }
    if (!current) continue;
    const source =
      line.match(/^\s*-\s*["']?(\.\.?\/[^:"'\s]*)/) ?? line.match(/^\s*source:\s*["']?(\.\.?\/[^"'\s]*)/);
    if (source) found.push(source[1]);
  }
  return found;
}

function readers(config, tracked) {
  const byName = Object.fromEntries(legs(config).map((l) => [l.name, l]));
  const out = [];
  const add = (leg, file, paths, onlyTracked = false) => out.push({ leg: byName[leg], file, paths, onlyTracked });

  for (const module of ['cib7', 'backend']) {
    const leg = `java (${module})`;
    for (const file of tracked.filter((f) => f.startsWith(`${module}/src/test/`) && f.endsWith('.java'))) {
      add(leg, file, (text) =>
        collectAll(/\b(?:existing|Path\.of)\(\s*"(\.\.\/[^"]*)"/g, text, (l) => resolveFrom(module, l)),
      );
    }
    if (tracked.includes(`${module}/pom.xml`)) {
      add(leg, `${module}/pom.xml`, (text) =>
        collectAll(/\$\{project\.basedir\}\/(\.\.\/[^<"\s]*)/g, text, (l) => resolveFrom(module, l)),
      );
    }
  }
  for (const file of tracked.filter((f) => /^frontend\/src\/.*\.tsx?$/.test(f))) {
    add('frontend', file, (text) => [
      ...collectAll(/\bresolve\(\s*REPO_ROOT\s*,\s*'([^']*)'/g, text, (l) => resolveFrom('', l)),
      ...collectAll(/'((?:\.\.\/)+[^']*)'/g, text, (l) => resolveFrom(posix.dirname(file), l)),
    ]);
  }
  for (const file of tracked.filter((f) => /^mcp\/src\/.*\.ts$/.test(f))) {
    add('mcp', file, (text) => [
      ...collectAll(/\bjoin\(\s*(?:REPO_ROOT|repo)\s*,\s*'([^']*)'/g, text, (l) => resolveFrom('', l)),
      ...collectAll(/'((?:\.\.\/)+[^']*)'/g, text, (l) => resolveFrom(posix.dirname(file), l)),
    ]);
  }
  for (const compose of ['docker-compose.yml', 'deploy/docker-compose.yml']) {
    if (!tracked.includes(compose)) continue;
    add(
      `keycloak-persistence (${compose})`,
      compose,
      (text) =>
        composeSources(text, PERSISTENCE_SERVICES)
          .map((s) => resolveFrom(posix.dirname(compose), s))
          .filter(Boolean),
      true,
    );
  }
  return out;
}

/**
 * Paths a module names literally that its leg's filter does not cover. A compose
 * source git does not track (deploy/branding, created by the check) cannot change
 * in a diff and is skipped; a literal in code is never skipped.
 */
export function drift(config, root, tracked) {
  const problems = [];
  for (const { leg, file, paths, onlyTracked } of readers(config, tracked)) {
    const text = readFileSync(join(root, file), 'utf8');
    for (const path of new Set(paths(text))) {
      if (onlyTracked && !tracked.some((t) => matches(`${path}/`, t) || t === path)) continue;
      if (!leg.paths.some((e) => matches(e, path))) {
        problems.push(`${path} (read by ${file}) is not covered by the filter of ${leg.name}`);
      }
    }
  }
  return problems;
}

export function missingEntries(config, tracked) {
  const entries = [...legs(config).flatMap((l) => l.paths), ...config.inert];
  return [...new Set(entries)]
    .filter((e) => !tracked.some((t) => matches(e, t)))
    .map((e) => `${e} in paths.json matches no file in git`);
}

function gitTracked(root) {
  return execFileSync('git', ['-c', 'core.quotepath=false', 'ls-files', '-z'], { cwd: root, encoding: 'utf8' })
    .split('\0')
    .filter(Boolean);
}

function runCheck() {
  const root = join(HERE, '..', '..');
  const config = loadConfig();
  const tracked = gitTracked(root);
  const missing = missingEntries(config, tracked);
  const uncovered = drift(config, root, tracked);
  for (const p of [...missing, ...uncovered]) console.error(`paths.json drift: ${p}`);
  if (missing.length > 0) console.error('Remove or correct that entry in .github/ci/paths.json.');
  if (uncovered.length > 0) {
    console.error('Add the path to that leg in .github/ci/paths.json (docs/ci-cd.md, "CI path filters").');
  }
  if (missing.length + uncovered.length > 0) process.exit(1);
  console.log('paths.json covers every path the modules name literally.');
}

function summary(config, result, files, context) {
  const rows = legs(config).map((l) => {
    const value = result.outputs[l.output];
    const on = l.leg === null ? value : value.includes(l.leg);
    return `| ${l.name} | ${on ? 'runs' : 'skipped'} |`;
  });
  const listed = files.length > 0 ? files.map((f) => `- \`${f}\``).join('\n') : '- (none)';
  return [
    '## Quality job selection',
    '',
    `Event: ${context.event}, ref: ${context.ref}, diff base: ${context.base || 'none'}`,
    '',
    `Rule: ${result.rule}`,
    '',
    '| Job | Result |',
    '|---|---|',
    ...rows,
    '',
    `<details><summary>${files.length} changed file(s)</summary>`,
    '',
    listed,
    '',
    '</details>',
    '',
  ].join('\n');
}

function runSelect() {
  const config = loadConfig();
  const env = process.env;
  let baseError = env.BASE_ERROR || '';
  let files = [];
  if (!baseError && DIFF_EVENTS.has(env.EVENT_NAME) && !env.REF?.startsWith('refs/tags/')) {
    try {
      files = readFileSync(env.CHANGED_FILES, 'utf8')
        .split(/\r?\n/)
        .map((f) => f.trim())
        .filter(Boolean);
    } catch (e) {
      baseError = `cannot read the changed file list (${e.message})`;
    }
  }
  const result = select(config, { event: env.EVENT_NAME, ref: env.REF, files, baseError });
  const lines = Object.entries(result.outputs).map(
    ([k, v]) => `${k}=${Array.isArray(v) ? JSON.stringify(v) : String(v)}`,
  );
  console.log(`Event: ${env.EVENT_NAME}, ref: ${env.REF}, diff base: ${env.DIFF_BASE || 'none'}`);
  console.log(`Rule: ${result.rule}`);
  for (const l of lines) console.log(l);
  if (env.GITHUB_OUTPUT) appendFileSync(env.GITHUB_OUTPUT, `${lines.join('\n')}\n`);
  if (env.GITHUB_STEP_SUMMARY) {
    appendFileSync(
      env.GITHUB_STEP_SUMMARY,
      summary(config, result, files, { event: env.EVENT_NAME, ref: env.REF, base: env.DIFF_BASE }),
    );
  }
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  if (process.argv.includes('--check')) runCheck();
  else runSelect();
}
