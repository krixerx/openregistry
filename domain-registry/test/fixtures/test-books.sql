-- A registry written exactly as the service-builder skill (step 9b) generates one for a spec
-- with every operation: entity `test-books`, key `code`, list and lookup internal, upsert and
-- increment of `lastNumber`. No service declares writes yet, so this fixture is what proves
-- their SQL; run-tests.sh applies it as the owner after the migrations.

CREATE TABLE data.test_books (
  code        varchar(20)  NOT NULL,
  title       varchar(100) NOT NULL,
  last_number integer,
  PRIMARY KEY (code)
);

CREATE FUNCTION data.test_books_json(v data.test_books) RETURNS jsonb
LANGUAGE sql STABLE SET search_path = '' AS $$
  SELECT jsonb_build_object(
    'code', v.code,
    'title', v.title,
    'lastNumber', v.last_number)
$$;

CREATE FUNCTION api.list_test_books() RETURNS jsonb
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = '' AS $$
  SELECT COALESCE(jsonb_agg(data.test_books_json(v) ORDER BY v.code), '[]'::jsonb)
  FROM (SELECT * FROM data.test_books ORDER BY code LIMIT 1000) v
$$;

CREATE FUNCTION api.lookup_test_books(code text) RETURNS jsonb
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  hit data.test_books;
BEGIN
  SELECT * INTO hit FROM data.test_books v WHERE v.code = lookup_test_books.code;
  IF NOT FOUND THEN
    RAISE SQLSTATE 'PT404' USING MESSAGE = 'not_found';
  END IF;
  RETURN data.test_books_json(hit);
END
$$;

CREATE FUNCTION api.upsert_test_books(code text, "row" jsonb) RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  k text := upsert_test_books.code;
  r jsonb := upsert_test_books."row";
  stored data.test_books;
BEGIN
  PERFORM data.check_row(r, '{"code": {"type": "string", "maxLength": 20},
    "title": {"type": "string", "maxLength": 100}, "lastNumber": {"type": "integer"}}');
  IF k IS NULL OR char_length(k) NOT BETWEEN 1 AND 20 THEN
    RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_key';
  END IF;
  IF r ? 'code' AND r ->> 'code' IS DISTINCT FROM k THEN
    RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_row', DETAIL = 'code differs from the key';
  END IF;
  BEGIN
    LOOP
      UPDATE data.test_books t SET
        title = CASE WHEN r ? 'title' THEN r ->> 'title' ELSE t.title END,
        last_number = CASE WHEN r ? 'lastNumber' THEN (r ->> 'lastNumber')::integer ELSE t.last_number END
      WHERE t.code = k
      RETURNING * INTO stored;
      EXIT WHEN FOUND;
      BEGIN
        INSERT INTO data.test_books (code, title, last_number)
        VALUES (k, r ->> 'title', (r ->> 'lastNumber')::integer)
        RETURNING * INTO stored;
        EXIT;
      EXCEPTION WHEN unique_violation THEN
        -- A parallel insert of the same key won; the next pass updates its row.
      END;
    END LOOP;
  EXCEPTION WHEN not_null_violation OR check_violation THEN
    RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_row', DETAIL = SQLERRM;
  END;
  RETURN data.test_books_json(stored);
END
$$;

CREATE FUNCTION api.increment_test_books(code text, "by" integer) RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  step integer := data.check_increment(increment_test_books."by");
  stored data.test_books;
BEGIN
  UPDATE data.test_books t SET last_number = COALESCE(t.last_number, 0) + step
  WHERE t.code = increment_test_books.code
  RETURNING * INTO stored;
  IF NOT FOUND THEN
    RAISE SQLSTATE 'PT404' USING MESSAGE = 'not_found';
  END IF;
  RETURN data.test_books_json(stored);
END
$$;

REVOKE EXECUTE ON FUNCTION
    data.test_books_json(data.test_books),
    api.list_test_books(),
    api.lookup_test_books(text),
    api.upsert_test_books(text, jsonb),
    api.increment_test_books(text, integer)
  FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    api.list_test_books(),
    api.lookup_test_books(text),
    api.upsert_test_books(text, jsonb),
    api.increment_test_books(text, integer)
  TO registry_engine;

INSERT INTO data.test_books (code, title, last_number) VALUES
  ('BOOK-A', 'Book A', 0);
