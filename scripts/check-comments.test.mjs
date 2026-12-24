import assert from 'node:assert/strict';
import { test } from 'node:test';
import { longestHeader, problems } from './check-comments.mjs';

const header = (n) => `/**\n${' * text\n'.repeat(n)} */\nclass A {}\n`;
const none = { allowed: {}, toShorten: [] };

test('counts lines with text in top-level comments only', () => {
  assert.equal(longestHeader('A.java', header(4)), 4);
  assert.equal(longestHeader('A.java', '/** One line. */\nclass A {}'), 1);
  assert.equal(longestHeader('A.java', '/**\r\n * One.\r\n *\r\n * <p>Two.\r\n */\r\nclass A {}'), 2);
  assert.equal(longestHeader('A.java', 'class A {\n  /**\n   * a\n   * b\n   * c\n   * d\n   */\n}'), 0);
  assert.equal(longestHeader('a.dart', '/// a\n/// b\n///\n/// c\n/// d\nclass A {}\n'), 4);
});

test('refuses a long header that is not listed', () => {
  assert.equal(problems(new Map([['A.java', 3]]), none).length, 0);
  assert.match(problems(new Map([['A.java', 4]]), none)[0], /header of 4 lines/);
  assert.equal(problems(new Map([['A.java', 4]]), { allowed: {}, toShorten: ['A.java'] }).length, 0);
});

test('refuses an entry that is no longer needed or has no reason', () => {
  assert.match(problems(new Map([['A.java', 2]]), { allowed: {}, toShorten: ['A.java'] })[0], /remove it/);
  assert.match(problems(new Map(), { allowed: { 'Gone.java': 'x' }, toShorten: [] })[0], /remove it/);
  assert.match(problems(new Map([['A.java', 9]]), { allowed: { 'A.java': ' ' }, toShorten: [] })[0], /reason/);
});
