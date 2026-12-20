-- Checks of the domain registry's baseline and of the write fixture, run by run-tests.sh as the
-- superuser against a freshly migrated database. Calls go through SET ROLE to the roles
-- PostgREST switches to: registry_anon without a token, registry_engine with the engine's,
-- registry_backend with the backend's.
\set ON_ERROR_STOP on
\o /dev/null

CREATE FUNCTION pg_temp.expect_error(statement text, state text, message text) RETURNS void
LANGUAGE plpgsql AS $$
BEGIN
  EXECUTE statement;
  RAISE EXCEPTION 'expected % % from: %', state, message, statement;
EXCEPTION WHEN OTHERS THEN
  IF SQLSTATE <> state OR (message IS NOT NULL AND SQLERRM <> message) THEN
    RAISE EXCEPTION 'expected % % but got % % from: %', state, message, SQLSTATE, SQLERRM, statement;
  END IF;
END
$$;

-- Grants, for every entity at once: nobody gets a function through PUBLIC, the anonymous role
-- may run list functions only, and no API role may run a helper in `data`.
DO $$
DECLARE
  f record;
BEGIN
  FOR f IN SELECT p.oid, n.nspname, p.proname, p.proacl FROM pg_proc p
           JOIN pg_namespace n ON n.oid = p.pronamespace WHERE n.nspname IN ('api', 'data') LOOP
    ASSERT f.proacl IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM unnest(f.proacl) a WHERE a::text LIKE '=%'),
      format('%I.%I is executable by PUBLIC', f.nspname, f.proname);
    ASSERT f.nspname = 'api' OR NOT (has_function_privilege('registry_anon', f.oid, 'EXECUTE')
        OR has_function_privilege('registry_engine', f.oid, 'EXECUTE')
        OR has_function_privilege('registry_backend', f.oid, 'EXECUTE')),
      format('an API role may run the helper data.%I', f.proname);
    ASSERT NOT has_function_privilege('registry_anon', f.oid, 'EXECUTE') OR f.proname LIKE 'list\_%',
      format('registry_anon may run api.%I, which is not a list', f.proname);
    ASSERT NOT has_function_privilege('registry_backend', f.oid, 'EXECUTE')
        OR f.proname ~ '^(get|save_draft|submit|delete_draft)_',
      format('registry_backend may run api.%I', f.proname);
    ASSERT NOT has_function_privilege('registry_engine', f.oid, 'EXECUTE')
        OR f.proname !~ '^(save_draft|submit|delete_draft)_',
      format('registry_engine may run api.%I, which writes the application', f.proname);
  END LOOP;
  ASSERT NOT has_function_privilege('registry_anon', 'api.list_test_books()', 'EXECUTE'),
    'an internal list is not anonymous';
  ASSERT has_function_privilege('registry_anon', 'api.list_vehicles()', 'EXECUTE'),
    'the public vehicle list is anonymous';
END $$;

SET ROLE registry_anon;

DO $$
DECLARE l jsonb := api.list_vehicles();
BEGIN
  ASSERT jsonb_array_length(l) = 10, 'ten seeded vehicles';
  ASSERT l -> 0 ->> 'make' = 'Audi', 'ordered by make';
  ASSERT l -> 0 ? 'fuelType' AND l -> 0 ? 'ageYears', 'camelCase fields and the derived age';
END $$;

SELECT pg_temp.expect_error($$SELECT api.lookup_vehicles('WP0AB2A91KS123456')$$, '42501', NULL);
SELECT pg_temp.expect_error($$SELECT api.list_test_books()$$, '42501', NULL);
SELECT pg_temp.expect_error($$SELECT api.upsert_test_books('BOOK-B', '{"title": "B"}')$$, '42501', NULL);
SELECT pg_temp.expect_error($$SELECT api.increment_test_books('BOOK-A', 1)$$, '42501', NULL);
SELECT pg_temp.expect_error($$SELECT count(*) FROM data.vehicles$$, '42501', NULL);
SELECT pg_temp.expect_error($$INSERT INTO data.vehicles VALUES ('X', 'X', 'X', 2000, 1, 'X')$$, '42501', NULL);
SELECT pg_temp.expect_error($$SELECT data.check_increment(1)$$, '42501', NULL);

RESET ROLE;
SET ROLE registry_engine;

DO $$
DECLARE v jsonb := api.lookup_vehicles('WP0AB2A91KS123456');
BEGIN
  ASSERT v ->> 'make' = 'Porsche' AND (v ->> 'value')::numeric = 88000, 'the seeded Porsche';
  ASSERT (v ->> 'ageYears')::int = extract(year FROM current_date)::int - 2019, 'age computed when read';
END $$;

SELECT pg_temp.expect_error($$SELECT api.lookup_vehicles('AAAAAAAAAAAAAAAAA')$$, 'PT404', 'not_found');
SELECT pg_temp.expect_error($$SELECT count(*) FROM data.vehicles$$, '42501', NULL);

-- Upsert: inserts, then changes only the fields sent; refuses what breaks a rule.
DO $$
DECLARE b jsonb;
BEGIN
  b := api.upsert_test_books('BOOK-B', '{"title": "Book B", "lastNumber": 5}');
  ASSERT b ->> 'code' = 'BOOK-B' AND (b ->> 'lastNumber')::int = 5, 'inserted';
  b := api.upsert_test_books('BOOK-B', '{"title": "Book B, 2nd ed."}');
  ASSERT b ->> 'title' = 'Book B, 2nd ed.' AND (b ->> 'lastNumber')::int = 5, 'updated only the title';
  b := api.upsert_test_books('BOOK-B', '{}');
  ASSERT b ->> 'title' = 'Book B, 2nd ed.', 'an empty row changes nothing';
END $$;

SELECT pg_temp.expect_error($$SELECT api.upsert_test_books('BOOK-C', '{"title": "C", "owner": "x"}')$$, 'PT400', 'invalid_row');
SELECT pg_temp.expect_error($$SELECT api.upsert_test_books('BOOK-C', '{"title": 7}')$$, 'PT400', 'invalid_row');
SELECT pg_temp.expect_error($$SELECT api.upsert_test_books('BOOK-C', '{"title": "C", "lastNumber": 1.5}')$$, 'PT400', 'invalid_row');
SELECT pg_temp.expect_error($$SELECT api.upsert_test_books('BOOK-C', '{"title": "C", "lastNumber": 99999999999}')$$, 'PT400', 'invalid_row');
SELECT pg_temp.expect_error(
  format($$SELECT api.upsert_test_books('BOOK-C', '{"title": "%s"}')$$, repeat('x', 101)), 'PT400', 'invalid_row');
SELECT pg_temp.expect_error($$SELECT api.upsert_test_books('BOOK-C', '{"lastNumber": 1}')$$, 'PT400', 'invalid_row');
SELECT pg_temp.expect_error($$SELECT api.upsert_test_books('BOOK-C', '{"code": "BOOK-D", "title": "C"}')$$, 'PT400', 'invalid_row');
SELECT pg_temp.expect_error($$SELECT api.upsert_test_books('BOOK-C', '[]')$$, 'PT400', 'invalid_row');
SELECT pg_temp.expect_error($$SELECT api.upsert_test_books(repeat('K', 21), '{"title": "C"}')$$, 'PT400', 'invalid_key');

-- Increment: adds and returns the row; a missing row or a step out of range is refused.
DO $$
BEGIN
  ASSERT (api.increment_test_books('BOOK-A', 1) ->> 'lastNumber')::int = 1, 'first number';
  ASSERT (api.increment_test_books('BOOK-A', 2) ->> 'lastNumber')::int = 3, 'next number';
END $$;
SELECT pg_temp.expect_error($$SELECT api.increment_test_books('NO-SUCH', 1)$$, 'PT404', 'not_found');
SELECT pg_temp.expect_error($$SELECT api.increment_test_books('BOOK-A', 0)$$, 'PT400', 'invalid_increment');
SELECT pg_temp.expect_error($$SELECT api.increment_test_books('BOOK-A', 1001)$$, 'PT400', 'invalid_increment');


-- Case records: the backend drafts and submits form fields, the engine records owner and engine
-- fields and reads facts of submitted values only. Neither can write the other's fields.
RESET ROLE;
SET ROLE registry_engine;

DO $$
DECLARE c jsonb;
BEGIN
  c := api.update_test_cases('pi-1', '{"ownerFirstName": "Mari", "ownerEmail": "mari@example.org"}');
  ASSERT c ->> 'status' = 'draft' AND c ->> 'ownerFirstName' = 'Mari', 'the owner row is a draft';
  c := api.update_test_cases('pi-1', '{"fee": 265}');
  ASSERT c ->> 'ownerEmail' = 'mari@example.org' AND (c ->> 'fee')::numeric = 265,
    'update changes only the fields sent';
END $$;

SELECT pg_temp.expect_error($$SELECT api.facts_test_cases('pi-1')$$, 'PT404', 'not_found');
SELECT pg_temp.expect_error($$SELECT api.update_test_cases('pi-1', '{"title": "Forged"}')$$, 'PT400', 'invalid_row');
SELECT pg_temp.expect_error($$SELECT api.update_test_cases('pi-1', '{"members": []}')$$, 'PT400', 'invalid_row');
SELECT pg_temp.expect_error($$SELECT api.submit_test_cases('pi-1', 't1', '{}', '{}')$$, '42501', NULL);
SELECT pg_temp.expect_error($$SELECT api.save_draft_test_cases('pi-1', '{}')$$, '42501', NULL);
SELECT pg_temp.expect_error($$SELECT api.delete_draft_test_cases('pi-1')$$, '42501', NULL);

RESET ROLE;
SET ROLE registry_backend;

SELECT pg_temp.expect_error($$SELECT api.update_test_cases('pi-1', '{"outcome": "approved"}')$$, '42501', NULL);
SELECT pg_temp.expect_error($$SELECT api.facts_test_cases('pi-1')$$, '42501', NULL);
SELECT pg_temp.expect_error($$SELECT api.lookup_vehicles('WP0AB2A91KS123456')$$, '42501', NULL);
SELECT pg_temp.expect_error($$SELECT api.upsert_test_books('BOOK-X', '{"title": "X"}')$$, '42501', NULL);
SELECT pg_temp.expect_error($$SELECT count(*) FROM data.test_cases$$, '42501', NULL);

-- Drafts take any subset, checked for types, lengths and list shape only.
DO $$
DECLARE c jsonb;
BEGIN
  c := api.save_draft_test_cases('pi-1', '{"title": "Half done", "members": [{"firstName": "Ann"}]}');
  ASSERT c -> 'draft' ->> 'title' = 'Half done' AND c ->> 'title' IS NULL, 'a draft is not a submit';
  ASSERT c ->> 'status' = 'draft' AND c ->> 'ownerFirstName' = 'Mari', 'the owner fields stay';
END $$;

SELECT pg_temp.expect_error($$SELECT api.save_draft_test_cases('pi-1', '{"outcome": "approved"}')$$, 'PT400', 'invalid_row');
SELECT pg_temp.expect_error($$SELECT api.save_draft_test_cases('pi-1', '{"ownerFirstName": "Eve"}')$$, 'PT400', 'invalid_row');
SELECT pg_temp.expect_error($$SELECT api.save_draft_test_cases('pi-1', '{"members": {"firstName": "Ann"}}')$$, 'PT400', 'invalid_row');
SELECT pg_temp.expect_error($$SELECT api.save_draft_test_cases('pi-1', '{"members": ["Ann"]}')$$, 'PT400', 'invalid_row');
SELECT pg_temp.expect_error($$SELECT api.save_draft_test_cases('pi-1', '{"members": [{"firstName": "Ann", "role": "x"}]}')$$, 'PT400', 'invalid_row');
SELECT pg_temp.expect_error($$SELECT api.save_draft_test_cases('pi-1', '{"members": [{"code": 38001010000}]}')$$, 'PT400', 'invalid_row');
SELECT pg_temp.expect_error(
  format($$SELECT api.save_draft_test_cases('pi-1', '{"members": [{"firstName": "%s"}]}')$$, repeat('x', 51)), 'PT400', 'invalid_row');
SELECT pg_temp.expect_error(
  $$SELECT api.save_draft_test_cases('pi-1', '{"members": [{}, {}, {}, {}, {}, {}]}')$$, 'PT400', 'invalid_row');
SELECT pg_temp.expect_error($$SELECT api.save_draft_test_cases(repeat('k', 65), '{}')$$, 'PT400', 'invalid_key');

-- A submit needs the required fields and the metadata, assigns party ids by position and clears
-- the draft; a later submit replaces every form field.
SELECT pg_temp.expect_error(
  $$SELECT api.submit_test_cases('pi-1', 't1', '{"processDefinitionKey": "testCases", "processDefinitionVersion": 1, "formId": "case-form", "submittedBy": "bart"}', '{"title": "T"}')$$,
  'PT400', 'invalid_row');
SELECT pg_temp.expect_error(
  $$SELECT api.submit_test_cases('pi-1', 't1', '{"processDefinitionKey": "testCases", "processDefinitionVersion": 1, "formId": "case-form", "submittedBy": "bart"}', '{"title": " ", "amount": 1, "members": [], "age": 30}')$$,
  'PT400', 'invalid_row');
SELECT pg_temp.expect_error(
  $$SELECT api.submit_test_cases('pi-1', 't1', '{"formId": "case-form"}', '{"title": "T", "amount": 1, "members": [], "age": 30}')$$,
  'PT400', 'invalid_meta');
SELECT pg_temp.expect_error(
  $$SELECT api.submit_test_cases('pi-1', '', '{"processDefinitionKey": "testCases", "processDefinitionVersion": 1, "formId": "case-form", "submittedBy": "bart"}', '{"title": "T", "amount": 1, "members": [], "age": 30}')$$,
  'PT400', 'invalid_meta');

DO $$
DECLARE
  meta jsonb := '{"processDefinitionKey": "testCases", "processDefinitionVersion": 3, "formId": "case-form", "submittedBy": "bart"}';
  c jsonb;
BEGIN
  c := api.submit_test_cases('pi-1', 'task-1', meta, '{"title": "Acme", "amount": 2500,
    "members": [{"firstName": "Ann", "code": "38001010000"}], "age": 30, "region": "abroad",
    "cosigners": [{"name": "Bo", "email": "bo@example.org", "partyId": "p9"}, {"name": "Cy", "email": "cy@example.org"}]}');
  ASSERT c ->> 'status' = 'submitted' AND c ->> 'operationId' = 'task-1', 'submitted under the task';
  ASSERT c ->> 'processDefinitionKey' = 'testCases' AND (c ->> 'processDefinitionVersion')::int = 3
    AND c ->> 'formId' = 'case-form' AND c ->> 'submittedBy' = 'bart' AND c ? 'submittedAt', 'metadata';
  ASSERT c -> 'draft' = 'null'::jsonb, 'the draft is cleared';
  ASSERT c -> 'cosigners' -> 0 ->> 'partyId' = 'p1' AND c -> 'cosigners' -> 1 ->> 'partyId' = 'p2',
    'party ids by position, the sent one replaced';
  ASSERT c ->> 'ownerFirstName' = 'Mari' AND (c ->> 'fee')::numeric = 265, 'owner and engine fields stay';

  c := api.save_draft_test_cases('pi-1', '{"title": "Acme 2"}');
  ASSERT c ->> 'status' = 'submitted' AND c ->> 'title' = 'Acme', 'a later draft leaves the submit';

  c := api.submit_test_cases('pi-1', 'task-2', meta, '{"title": "Acme", "amount": 3000, "members": [], "age": 17}');
  ASSERT c ->> 'region' IS NULL AND c -> 'cosigners' = 'null'::jsonb, 'a resubmit replaces every form field';
  ASSERT c ->> 'operationId' = 'task-2', 'the new task';
END $$;

SELECT pg_temp.expect_error($$SELECT api.delete_draft_test_cases('pi-1')$$, 'PT409', 'submitted');
SELECT pg_temp.expect_error($$SELECT api.delete_draft_test_cases('pi-none')$$, 'PT404', 'not_found');

DO $$
BEGIN
  PERFORM api.save_draft_test_cases('pi-2', '{"title": "Abandoned"}');
  ASSERT (api.delete_draft_test_cases('pi-2') ->> 'deleted')::boolean, 'a draft is deleted';
END $$;
SELECT pg_temp.expect_error($$SELECT api.get_test_cases('pi-2')$$, 'PT404', 'not_found');

RESET ROLE;
SET ROLE registry_engine;

-- Facts: each rule, from the submitted values only, and nothing personal.
DO $$
DECLARE f jsonb;
BEGIN
  f := api.facts_test_cases('pi-1');
  ASSERT (f ->> 'amount')::numeric = 3000, '= field';
  ASSERT f -> 'adult' = 'false'::jsonb, 'at least 18';
  ASSERT f ->> 'region' = 'home', 'the default of an absent value';
  ASSERT f -> 'ownerHasEmail' = 'true'::jsonb, 'is an email';
  ASSERT f -> 'cosigners' = '[]'::jsonb, 'party ids of an absent list';
  ASSERT (f ->> 'memberCount')::int = 0, 'count of';
  ASSERT NOT f::text ~ '(Mari|Acme|example\.org|38001010000)', 'no name, email, code or title';
END $$;

RESET ROLE;
SET ROLE registry_backend;
DO $$
BEGIN
  PERFORM api.submit_test_cases('pi-1', 'task-3', '{"processDefinitionKey": "testCases", "processDefinitionVersion": 3, "formId": "case-form", "submittedBy": "bart"}',
    '{"title": "Acme", "amount": 2500, "members": [{"firstName": "Ann", "code": "38001010000"}], "age": 30,
      "cosigners": [{"name": "Bo", "email": "bo@example.org"}]}');
END $$;
RESET ROLE;
SET ROLE registry_engine;
DO $$
DECLARE f jsonb := api.facts_test_cases('pi-1');
BEGIN
  ASSERT f -> 'adult' = 'true'::jsonb AND f -> 'cosigners' = '[{"partyId": "p1"}]'::jsonb
    AND (f ->> 'memberCount')::int = 1, 'facts follow the latest submit';
  ASSERT NOT f::text ~ '(Bo|bo@)', 'a party is only its id';
  PERFORM api.update_test_cases('pi-3', '{"ownerEmail": "not an email"}');
  ASSERT api.get_test_cases('pi-1') ->> 'factsOperationId' = 'task-3', 'facts mark what they read';
END $$;

-- One submission per read: once the engine read task-3, a late submit of task-3 is refused,
-- so the values it routed on stay; a new task (a send-back round) submits again.
RESET ROLE;
DO $$
BEGIN
  ASSERT (SELECT provolatile FROM pg_proc WHERE oid = 'api.facts_test_cases(text)'::regprocedure) = 'v',
    'facts write, so they are volatile';
END $$;
SET ROLE registry_backend;
SELECT pg_temp.expect_error(
  $$SELECT api.submit_test_cases('pi-1', 'task-3', '{"processDefinitionKey": "testCases", "processDefinitionVersion": 3, "formId": "case-form", "submittedBy": "bart"}', '{"title": "Late", "amount": 9, "members": [], "age": 99}')$$,
  'PT409', 'consumed');
DO $$
DECLARE
  meta jsonb := '{"processDefinitionKey": "testCases", "processDefinitionVersion": 3, "formId": "case-form", "submittedBy": "bart"}';
  c jsonb := api.get_test_cases('pi-1');
BEGIN
  ASSERT c ->> 'title' = 'Acme' AND (c ->> 'amount')::numeric = 2500, 'the refused submit changed nothing';
  c := api.submit_test_cases('pi-1', 'task-4', meta, '{"title": "Round 2", "amount": 2600, "members": [], "age": 30}');
  ASSERT c ->> 'operationId' = 'task-4' AND c ->> 'title' = 'Round 2', 'a new task submits';
  c := api.submit_test_cases('pi-1', 'task-4', meta, '{"title": "Round 2b", "amount": 2700, "members": [], "age": 30}');
  ASSERT c ->> 'title' = 'Round 2b', 'before the engine reads it, a resubmit of the same task overwrites';
END $$;
RESET ROLE;
SET ROLE registry_engine;
DO $$
BEGIN
  ASSERT (api.facts_test_cases('pi-1') ->> 'amount')::numeric = 2700, 'the engine reads the last write';
END $$;
RESET ROLE;
SET ROLE registry_backend;
SELECT pg_temp.expect_error(
  $$SELECT api.submit_test_cases('pi-1', 'task-4', '{"processDefinitionKey": "testCases", "processDefinitionVersion": 3, "formId": "case-form", "submittedBy": "bart"}', '{"title": "Late", "amount": 9, "members": [], "age": 99}')$$,
  'PT409', 'consumed');

RESET ROLE;
UPDATE data.test_cases SET status = 'submitted' WHERE case_id = 'pi-3';
SET ROLE registry_engine;
DO $$
DECLARE f jsonb := api.facts_test_cases('pi-3');
BEGIN
  ASSERT f -> 'adult' = 'null'::jsonb, 'an absent age derives nothing';
  ASSERT f -> 'ownerHasEmail' = 'false'::jsonb, 'not an email';
END $$;

RESET ROLE;

DO $$
BEGIN
  ASSERT NOT EXISTS (SELECT 1 FROM data.test_books WHERE code = 'BOOK-C'), 'refused writes left nothing';
  ASSERT (SELECT outcome FROM data.test_cases WHERE case_id = 'pi-1') IS NULL, 'the backend set no outcome';
  ASSERT (SELECT title FROM data.test_cases WHERE case_id = 'pi-1') = 'Round 2b', 'the engine changed no application field';
  ASSERT (SELECT last_number FROM data.test_books WHERE code = 'BOOK-A') = 3, 'increments stored';
END $$;

\o
\echo 'domain registry SQL checks passed'
