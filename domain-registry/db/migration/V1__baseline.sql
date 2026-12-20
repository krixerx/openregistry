-- The domain registry: the platform's own registers (vehicles today), one table per entity a
-- service declares in docs/business/services/<service>/data/<entity>.md. Runs as the database
-- owner `registry`. Tables live in the private schema `data`; PostgREST serves only the functions
-- in `api`. This file holds what every entity shares; each entity is a generated
-- V1.<n>__<entity>.sql beside it (the service-builder skill, step 9b), part of the same baseline.

CREATE SCHEMA data;
CREATE SCHEMA api;

REVOKE ALL ON SCHEMA data FROM PUBLIC;
GRANT USAGE ON SCHEMA api TO registry_anon, registry_engine;

-- New functions get no PUBLIC execute; the generated files still revoke each one explicitly.
ALTER DEFAULT PRIVILEGES FOR ROLE registry REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC;

-- A row a write sends: only declared fields, each of its type, a string within its maxLength.
-- `fields` maps each field name to {"type": "string|integer|number|boolean", "maxLength": n}.
CREATE FUNCTION data.check_row(p_row jsonb, p_fields jsonb) RETURNS void
LANGUAGE plpgsql IMMUTABLE SET search_path = '' AS $$
DECLARE
  field text;
  value jsonb;
  spec  jsonb;
BEGIN
  IF p_row IS NULL OR jsonb_typeof(p_row) <> 'object' THEN
    RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_row',
      DETAIL = 'row must be an object of the registry''s fields.';
  END IF;
  FOR field, value IN SELECT * FROM jsonb_each(p_row) LOOP
    spec := p_fields -> field;
    IF spec IS NULL THEN
      RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_row', DETAIL = format('unknown field %s', field);
    END IF;
    CONTINUE WHEN jsonb_typeof(value) = 'null';
    IF (spec ->> 'type' = 'string' AND jsonb_typeof(value) <> 'string')
        OR (spec ->> 'type' = 'number' AND jsonb_typeof(value) <> 'number')
        OR (spec ->> 'type' = 'boolean' AND jsonb_typeof(value) <> 'boolean')
        OR (spec ->> 'type' = 'integer' AND (jsonb_typeof(value) <> 'number'
            OR value::text !~ '^-?[0-9]{1,10}$'
            OR value::text::bigint NOT BETWEEN -2147483648 AND 2147483647)) THEN
      RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_row',
        DETAIL = format('%s must be %s', field, spec ->> 'type');
    END IF;
    IF spec ? 'maxLength' AND char_length(value #>> '{}') > (spec ->> 'maxLength')::int THEN
      RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_row',
        DETAIL = format('%s is longer than %s characters', field, spec ->> 'maxLength');
    END IF;
  END LOOP;
END
$$;

CREATE FUNCTION data.check_increment(p_by integer) RETURNS integer
LANGUAGE plpgsql IMMUTABLE SET search_path = '' AS $$
BEGIN
  IF p_by IS NULL OR p_by NOT BETWEEN 1 AND 1000 THEN
    RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_increment', DETAIL = 'by is 1 to 1000.';
  END IF;
  RETURN p_by;
END
$$;

REVOKE EXECUTE ON ALL FUNCTIONS IN SCHEMA data FROM PUBLIC;

COMMENT ON SCHEMA api IS
  'Domain registry. list_<entity>, lookup_<entity>, upsert_<entity> and increment_<entity> per declared operation.';
