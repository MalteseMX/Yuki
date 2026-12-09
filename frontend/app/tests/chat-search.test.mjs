import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildFts5Query,
  escapeSqlLikePattern,
  extractSearchSnippet,
  hasCjkCharacters,
} from '../src/lib/chat-search.ts';

test('buildFts5Query sanitizes Latin multi-word queries and defers CJK queries to substring search', () => {
  assert.equal(buildFts5Query('  hello   world  '), '"hello"* "world"*');
  assert.equal(buildFts5Query('foo:bar* "quoted"'), '"foobar"* "quoted"*');
  assert.equal(buildFts5Query('   '), null);
  assert.equal(hasCjkCharacters('架构设计'), true);
  assert.equal(buildFts5Query('架构设计'), null);
  assert.equal(buildFts5Query('React 架构'), null);
});

test('escapeSqlLikePattern escapes wildcards and backslashes', () => {
  assert.equal(escapeSqlLikePattern('100%_test\\ok'), '100\\%\\_test\\\\ok');
});

test('extractSearchSnippet centers around match with ellipses', () => {
  const longText =
    'This is a long introduction paragraph that goes on and on before finally mentioning SQLCipher encryption in the middle of the message and continuing afterwards.';
  const snippet = extractSearchSnippet(longText, 'sqlcipher', 60);
  assert.ok(snippet.includes('SQLCipher'));
  assert.ok(snippet.startsWith('…'));
  assert.ok(snippet.endsWith('…'));
  assert.ok(snippet.length <= 64);
});
