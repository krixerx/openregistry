/**
 * Fails when the header comment of a class or another top-level declaration is longer than three
 * lines (.claude/rules/code-comments.md). check-comments.json lists the files that may differ.
 */
import { execFileSync } from 'node:child_process';
import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

export const MAX_LINES = 3;

const HERE = dirname(fileURLToPath(import.meta.url));
const ROOT = join(HERE, '..');
const LIST = join(HERE, 'check-comments.json');

const BLOCK = /^\/\*\*(.*?)\*\//gms;
const DART_BLOCK = /^(?:\/\/\/.*\r?\n)+/gm;

/** The longest header in a source file, in lines with text; 0 without one. */
export function longestHeader(path, source) {
  const blocks = path.endsWith('.dart')
    ? [...source.matchAll(DART_BLOCK)].map((m) => m[0])
    : [...source.matchAll(BLOCK)].map((m) => m[1]);
  return Math.max(0, ...blocks.map(textLines));
}

function textLines(block) {
  return block.split('\n').filter((line) => line.replace(/^\s*(\/\/\/|\*)?/, '').trim()).length;
}

/** What is wrong, given each file's longest header and the two lists. */
export function problems(headers, { allowed, toShorten }) {
  const found = [];
  const listed = new Set([...Object.keys(allowed), ...toShorten]);
  for (const [path, lines] of headers) {
    if (lines > MAX_LINES && !listed.has(path)) {
      found.push(`${path}: a header of ${lines} lines, at most ${MAX_LINES} allowed`);
    }
  }
  for (const path of listed) {
    if (!((headers.get(path) ?? 0) > MAX_LINES)) {
      found.push(`${path}: has no long header any more, remove it from check-comments.json`);
    }
  }
  for (const [path, reason] of Object.entries(allowed)) {
    if (!reason.trim()) found.push(`${path}: allowed without a reason`);
    if (toShorten.includes(path)) found.push(`${path}: is in both lists`);
  }
  return found;
}

function readHeaders() {
  const files = execFileSync(
    'git',
    ['ls-files', '-z', '-co', '--exclude-standard', '*.java', '*.ts', '*.tsx', '*.js', '*.mjs', '*.dart'],
    { cwd: ROOT, encoding: 'utf8' },
  );
  const headers = new Map();
  for (const path of files.split('\0').filter(Boolean)) {
    try {
      headers.set(path, longestHeader(path, readFileSync(join(ROOT, path), 'utf8')));
    } catch (e) {
      // Deleted in the working tree but still in the index.
      if (e.code !== 'ENOENT') throw e;
    }
  }
  return headers;
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
  const lists = JSON.parse(readFileSync(LIST, 'utf8'));
  const headers = readHeaders();
  if (process.argv.includes('--prune')) {
    lists.toShorten = lists.toShorten.filter((path) => (headers.get(path) ?? 0) > MAX_LINES);
    writeFileSync(LIST, `${JSON.stringify(lists, null, 2)}\n`);
  }
  const found = problems(headers, lists);
  found.forEach((line) => console.error(line));
  console.log(
    `${headers.size} files checked, ${lists.toShorten.length} headers still to shorten, ${found.length} problems`,
  );
  process.exitCode = found.length ? 1 : 0;
}
