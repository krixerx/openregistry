/** The worked examples of design.md D10 and the drift check of D8, change ci-path-filters. */
import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { describe, test } from 'node:test';
import { composeSources, drift, loadConfig, select } from './select.mjs';

const config = loadConfig();
const NONE = {
  java: [],
  frontend: false,
  mcp: false,
  person_registry: false,
  domain_registry: false,
  document_renderer: false,
  persistence: false,
};
const ALL = {
  java: ['cib7', 'backend', 'document-service'],
  frontend: true,
  mcp: true,
  person_registry: true,
  domain_registry: true,
  document_renderer: true,
  persistence: true,
};

const pr = (...files) => select(config, { event: 'pull_request', ref: 'refs/pull/1/merge', files });

describe('selection', () => {
  test('PR #113 (routing examples and a security doc) runs nothing', () => {
    const r = pr(
      'deploy/traefik/dynamic/routes.yml.example',
      'docker-compose.dev.yml',
      'docs/security.md',
    );
    assert.deepEqual(r.outputs, NONE);
    assert.equal(r.all, false);
  });

  test('the shared rosette test data runs java cib7 and document-service, and the frontend', () => {
    assert.deepEqual(pr('frontend/src/components/rosette-vectors.json').outputs, {
      ...NONE,
      java: ['cib7', 'document-service'],
      frontend: true,
    });
  });

  test('a Typst template runs java document-service and the renderer check', () => {
    assert.deepEqual(pr('document-renderer/templates/openregistry/_layout.typ').outputs, {
      ...NONE,
      java: ['document-service'],
      document_renderer: true,
    });
  });

  test('a document descriptor and its schema run the renderer check too', () => {
    const r = pr('document-service/src/main/resources/documents/bcard-extract.yaml');
    assert.equal(r.outputs.document_renderer, true);
    assert.ok(r.outputs.java.includes('document-service'));
  });

  test('the category colours certificates repeat run java cib7 and document-service, and the frontend', () => {
    assert.deepEqual(pr('frontend/src/styles/tokens.css').outputs, {
      ...NONE,
      java: ['cib7', 'document-service'],
      frontend: true,
    });
  });

  test('a service spec runs java cib7 and backend, the frontend and mcp', () => {
    assert.deepEqual(pr('docs/business/services/vehicle-registration/README.md').outputs, {
      ...NONE,
      java: ['cib7', 'backend'],
      frontend: true,
      mcp: true,
    });
  });

  test('the deploy compose file runs java cib7 and document-service, and the persistence check', () => {
    assert.deepEqual(pr('deploy/docker-compose.yml').outputs, {
      ...NONE,
      java: ['cib7', 'document-service'],
      persistence: true,
    });
  });

  test('a login theme file runs java cib7 and the persistence check', () => {
    assert.deepEqual(pr('deploy/keycloak/themes/openregistry/login/theme.properties').outputs, {
      ...NONE,
      java: ['cib7'],
      persistence: true,
    });
  });

  test('a workflow file runs everything and names itself', () => {
    const r = pr('.github/workflows/quality.yml');
    assert.deepEqual(r.outputs, ALL);
    assert.match(r.rule, /\.github\/workflows\/quality\.yml/);
  });

  test('.gitattributes is on no list and runs everything', () => {
    const r = pr('.gitattributes');
    assert.deepEqual(r.outputs, ALL);
    assert.deepEqual(r.unknown, ['.gitattributes']);
  });

  test('a new top-level file runs everything and is named as unknown', () => {
    const r = pr('docs/ci-cd.md', 'ci-probe.txt');
    assert.deepEqual(r.outputs, ALL);
    assert.deepEqual(r.unknown, ['ci-probe.txt']);
    assert.match(r.rule, /ci-probe\.txt/);
  });

  test('a mobile file runs nothing', () => {
    assert.deepEqual(pr('mobile/lib/main.dart').outputs, NONE);
  });

  test('a push diffed from the last published commit keeps an earlier failed push in scope', () => {
    const r = select(config, {
      event: 'push',
      ref: 'refs/heads/main',
      files: ['cib7/src/main/java/com/openregistry/engine/App.java', 'docs/ci-cd.md'],
    });
    assert.deepEqual(r.outputs, { ...NONE, java: ['cib7'] });
  });

  for (const [event, ref] of [
    ['workflow_dispatch', 'refs/heads/main'],
    ['schedule', 'refs/heads/main'],
    ['push', 'refs/tags/v1.2.3'],
    ['merge_group', 'refs/heads/gh-readonly-queue/main/x'],
  ]) {
    test(`${event} on ${ref} runs everything whatever changed`, () => {
      const r = select(config, { event, ref, files: ['docs/security.md'] });
      assert.deepEqual(r.outputs, ALL);
      assert.equal(r.all, true);
    });
  }

  test('an unknown base with no file list runs everything', () => {
    const r = select(config, {
      event: 'push',
      ref: 'refs/heads/main',
      files: [],
      baseError: 'no successful publish run found',
    });
    assert.deepEqual(r.outputs, ALL);
    assert.match(r.rule, /no successful publish run found/);
  });

  test('a known base with no changed files runs nothing', () => {
    assert.deepEqual(pr().outputs, NONE);
  });

  test('e2e/persistence selects the persistence check and nothing else', () => {
    assert.deepEqual(pr('e2e/persistence/check.sh').outputs, {
      ...NONE,
      persistence: true,
    });
  });

  test('a person registry migration runs the person registry checks only', () => {
    assert.deepEqual(pr('person-registry/db/migration/V1__baseline.sql').outputs, {
      ...NONE,
      person_registry: true,
    });
  });

  test('the database init script runs both registries\' checks and the persistence check', () => {
    assert.deepEqual(pr('deploy/postgres/init/01-databases.sh').outputs, {
      ...NONE,
      person_registry: true,
      domain_registry: true,
      persistence: true,
    });
  });

  test('a generated registry file runs the domain registry checks and the cib7 pack checks', () => {
    assert.deepEqual(pr('domain-registry/db/migration/V1.1__vehicles.sql').outputs, {
      ...NONE,
      java: ['cib7'],
      domain_registry: true,
    });
  });

  test('patchbay/packages selects the cib7 Java leg only', () => {
    assert.deepEqual(pr('patchbay/packages/10-core-mail/manifest.json').outputs, {
      ...NONE,
      java: ['cib7'],
    });
  });

  test('e2e and patchbay outside their filtered folders are inert', () => {
    assert.deepEqual(pr('e2e/playwright/journey.spec.ts').outputs, NONE);
    assert.deepEqual(pr('patchbay/Dockerfile').outputs, NONE);
  });

  test('a prefix entry does not match a sibling with the same leading characters', () => {
    const r = pr('docker-compose.yml.bak');
    assert.equal(r.all, true);
    assert.deepEqual(r.unknown, ['docker-compose.yml.bak']);
  });
});

describe('drift check', () => {
  const tree = (files) => {
    const root = mkdtempSync(join(tmpdir(), 'ci-select-'));
    for (const [path, text] of Object.entries(files)) {
      mkdirSync(dirname(join(root, path)), { recursive: true });
      writeFileSync(join(root, path), text);
    }
    return { root, tracked: Object.keys(files) };
  };

  test('a cib7 test reading a new folder fails, naming the path and the leg', () => {
    const { root, tracked } = tree({
      'cib7/src/test/java/com/openregistry/engine/GraylogTest.java': 'var p = Path.of("../graylog/x");',
    });
    try {
      const problems = drift(config, root, tracked);
      assert.equal(problems.length, 1);
      assert.match(problems[0], /^graylog\/x .*java \(cib7\)$/);
    } finally {
      rmSync(root, { recursive: true, force: true });
    }
  });

  test('a frontend test reading a relative path outside its filter fails', () => {
    const { root, tracked } = tree({
      'frontend/src/pack/integrations.test.ts': "const dir = resolve(__dirname, '../../../patchbay/packages');",
    });
    try {
      const problems = drift(config, root, tracked);
      assert.equal(problems.length, 1);
      assert.match(problems[0], /^patchbay\/packages .*frontend$/);
    } finally {
      rmSync(root, { recursive: true, force: true });
    }
  });

  test('a test reading a parent of a filter entry is not covered', () => {
    const { root, tracked } = tree({
      'backend/src/test/java/com/openregistry/backend/X.java': 'existing("../frontend")',
    });
    try {
      assert.match(drift(config, root, tracked)[0], /^frontend .*java \(backend\)$/);
    } finally {
      rmSync(root, { recursive: true, force: true });
    }
  });

  test('a URL literal with "../../admin/integrations" is not a path read', () => {
    const { root, tracked } = tree({
      'cib7/src/test/java/com/openregistry/engine/OutboundCredentialsInterceptorTest.java':
        'client.get(URI.create(patchbay.url() + "/api/v1/integrations/../../../admin/integrations"));',
    });
    try {
      assert.deepEqual(drift(config, root, tracked), []);
    } finally {
      rmSync(root, { recursive: true, force: true });
    }
  });

  test('an untracked compose bind source is skipped, an uncovered tracked one is not', () => {
    const compose = [
      'services:',
      '  keycloak:',
      '    volumes:',
      '      - ./branding:/x:ro',
      '      - ./graylog/conf:/y:ro',
      '  mailpit:',
      '    volumes:',
      '      - ./scripts:/z',
    ].join('\n');
    const { root, tracked } = tree({
      'deploy/docker-compose.yml': compose,
      'deploy/graylog/conf/a.conf': '',
    });
    try {
      const problems = drift(config, root, tracked);
      assert.equal(problems.length, 1);
      assert.match(problems[0], /^deploy\/graylog\/conf .*keycloak-persistence$/);
    } finally {
      rmSync(root, { recursive: true, force: true });
    }
  });

  test('the compose scanner reads short and long bind sources of the named services only', () => {
    const compose = [
      'name: x',
      'services:',
      '  postgres:',
      '    image: postgres:17',
      '    volumes:',
      '      - postgres-data:/var/lib/postgresql/data',
      '      - ./postgres/init:/docker-entrypoint-initdb.d:ro',
      '# a comment at column 0 inside services',
      '  keycloak:',
      '    volumes:',
      '      - "./keycloak/themes:/opt/keycloak/themes:ro"',
      '      - type: bind',
      '        source: ./frontend/public/branding',
      '        target: /pack',
      '  backend:',
      '    volumes:',
      '      - ./backend/data:/data',
      '  keycloak-config:',
      '    volumes:',
      '      - ./keycloak/openregistry-realm.json:/config/realm.json:ro',
      'volumes:',
      '  postgres-data:',
      '    driver_opts:',
      '      - ./not/a/service:/x',
    ].join('\n');
    assert.deepEqual(composeSources(compose, ['postgres', 'postgres-setup', 'keycloak', 'keycloak-config']), [
      './postgres/init',
      './keycloak/themes',
      './frontend/public/branding',
      './keycloak/openregistry-realm.json',
    ]);
  });
});
