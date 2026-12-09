-- Checks of the person registry's baseline, run by run-tests.sh as the superuser against a
-- freshly migrated database. Calls go through SET ROLE persons_api, the role PostgREST uses.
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

SET ROLE persons_api;

-- The seeded person, found with spaces and lower case around the code.
DO $$
DECLARE p jsonb := api.find_person(' 39001010001 ');
BEGIN
  ASSERT p ->> 'given_name' = 'Bart' AND p ->> 'family_name' = 'Simpson', 'seeded Bart';
  ASSERT jsonb_array_length(p -> 'contacts') = 2, 'seeded contacts';
END $$;

-- Malformed codes are refused before the registry is read.
SELECT pg_temp.expect_error($$SELECT api.find_person('3900101000')$$, 'PT400', 'invalid_personal_code');
SELECT pg_temp.expect_error($$SELECT api.find_person('390010100011')$$, 'PT400', 'invalid_personal_code');
SELECT pg_temp.expect_error($$SELECT api.find_person('3900101000-')$$, 'PT400', 'invalid_personal_code');
SELECT pg_temp.expect_error(
  $$SELECT api.create_person('3900101000!', 'A', 'B', '[]', 'homer')$$, 'PT400', 'invalid_personal_code');
SELECT pg_temp.expect_error($$SELECT api.find_person('49912319999')$$, 'PT404', 'person_not_found');

-- A taken code is refused, whatever its case.
SELECT pg_temp.expect_error(
  $$SELECT api.create_person('39001010001', 'Other', 'Person', '[]', 'homer')$$, 'PT409', 'person_exists');

-- Contact rules.
SELECT pg_temp.expect_error(
  $$SELECT api.create_person('ab1234567cd', 'Lisa', 'Simpson',
      '[{"kind":"mobile","value":"+372 5000 0001","relation":"self","primary":true},
        {"kind":"mobile","value":"+372 5000 0002","relation":"self","primary":true}]', 'homer')$$,
  'PT400', 'two_primary_contacts');
SELECT pg_temp.expect_error(
  $$SELECT api.create_person('AB1234567CD', 'Lisa', 'Simpson',
      '[{"kind":"phone","value":"+372 600 0000","relation":"relative","primary":false}]', 'homer')$$,
  'PT400', 'invalid_contact');
SELECT pg_temp.expect_error(
  $$SELECT api.create_person('AB1234567CD', 'Lisa', 'Simpson',
      '[{"kind":"email","value":"not-an-email","relation":"self","primary":true}]', 'homer')$$,
  'PT400', 'invalid_contact');
SELECT pg_temp.expect_error(
  $$SELECT api.create_person('AB1234567CD', 'Lisa', 'Simpson', '[]', ' ')$$,
  'PT400', 'acting_user_required');

-- Every write is logged; a refused write left no person behind.
DO $$
DECLARE
  created jsonb := api.create_person('ab1234567cd', 'Lisa', 'Simpson',
    '[{"kind":"email","value":"lisa@example.com","relation":"self","primary":true},
      {"kind":"phone","value":"+372 600 0000","relation":"relative","name":"Marge Simpson","primary":true}]',
    'homer');
  id uuid := (created ->> 'id')::uuid;
BEGIN
  ASSERT created ->> 'personal_code' = 'AB1234567CD', 'code stored upper-cased';
  ASSERT created -> 'contacts' -> 1 ->> 'name' = 'Marge Simpson', 'secondary contact kept';
  PERFORM api.update_person(id, 'Lisa Marie', 'Simpson', created -> 'contacts', 'homer');
  PERFORM set_config('test.lisa', id::text, false);
END $$;

SELECT pg_temp.expect_error(
  $$SELECT api.update_person(current_setting('test.lisa')::uuid, 'Changed', 'Simpson',
    '[{"kind":"email","value":"a@example.com","relation":"self","primary":true},
      {"kind":"email","value":"b@example.com","relation":"self","primary":true}]', 'apu')$$,
  'PT400', 'two_primary_contacts');
SELECT pg_temp.expect_error(
  $$SELECT api.update_person(gen_random_uuid(), 'Lisa', 'Simpson', '[]', 'apu')$$,
  'PT404', 'person_not_found');

DO $$
DECLARE
  lisa uuid := current_setting('test.lisa')::uuid;
BEGIN
  ASSERT api.find_person('AB1234567CD') ->> 'given_name' = 'Lisa Marie', 'a refused update changed nothing';
  PERFORM api.update_person(lisa, 'Lisa Marie', 'Simpson',
    '[{"kind":"mobile","value":"+372 5000 0003","relation":"self","primary":true}]', 'apu');
END $$;

SELECT pg_temp.expect_error($$SELECT count(*) FROM registry.person$$, '42501', NULL);
SELECT pg_temp.expect_error($$SELECT count(*) FROM registry.change_log$$, '42501', NULL);
SELECT pg_temp.expect_error($$SELECT registry.person_json(gen_random_uuid())$$, '42501', NULL);

RESET ROLE;

DO $$
DECLARE
  lisa uuid := current_setting('test.lisa')::uuid;
  last registry.change_log;
BEGIN
  ASSERT (SELECT count(*) FROM registry.person WHERE personal_code = 'AB1234567CD') = 1, 'one Lisa';
  ASSERT (SELECT array_agg(action ORDER BY id) FROM registry.change_log WHERE person_id = lisa)
         = ARRAY['create_person', 'update_person', 'update_person'], 'three logged writes';
  SELECT * INTO last FROM registry.change_log WHERE person_id = lisa ORDER BY id DESC LIMIT 1;
  ASSERT last.acting_user = 'apu', 'acting user recorded';
  ASSERT last.before -> 'contacts' -> 1 ->> 'name' = 'Marge Simpson', 'removed contact kept in the log';
  ASSERT jsonb_array_length(last.after -> 'contacts') = 1, 'contacts replaced';
  ASSERT (SELECT count(*) FROM registry.contact WHERE person_id = lisa) = 1, 'old contacts removed';
END $$;

\o
\echo 'person registry SQL checks passed'
