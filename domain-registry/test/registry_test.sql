-- Checks of the domain registry's baseline and of the write fixture, run by run-tests.sh as the
-- superuser against a freshly migrated database. Calls go through SET ROLE to the roles
-- PostgREST switches to: registry_anon without a token, registry_engine with the engine's.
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
        OR has_function_privilege('registry_engine', f.oid, 'EXECUTE')),
      format('an API role may run the helper data.%I', f.proname);
    ASSERT NOT has_function_privilege('registry_anon', f.oid, 'EXECUTE') OR f.proname LIKE 'list\_%',
      format('registry_anon may run api.%I, which is not a list', f.proname);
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

RESET ROLE;

DO $$
BEGIN
  ASSERT NOT EXISTS (SELECT 1 FROM data.test_books WHERE code = 'BOOK-C'), 'refused writes left nothing';
  ASSERT (SELECT last_number FROM data.test_books WHERE code = 'BOOK-A') = 3, 'increments stored';
END $$;

\o
\echo 'domain registry SQL checks passed'
