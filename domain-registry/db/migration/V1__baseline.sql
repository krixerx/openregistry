-- The domain registry: the platform's own registers and case records, one table per entity a
-- service declares in docs/business/services/<service>/data/<entity>.md. Runs as the database
-- owner `registry`. Tables live in the private schema `data`; PostgREST serves only the functions
-- in `api`. This file holds what every entity shares and the certificate register, which belongs to
-- no single service; each entity is a generated V1.<n>__<entity>.sql beside it (the
-- service-builder skill, step 9b), part of the same baseline.

CREATE SCHEMA data;
CREATE SCHEMA api;

REVOKE ALL ON SCHEMA data FROM PUBLIC;
GRANT USAGE ON SCHEMA api TO registry_anon, registry_engine, registry_backend;

-- New functions get no PUBLIC execute; the generated files still revoke each one explicitly.
ALTER DEFAULT PRIVILEGES FOR ROLE registry REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC;

-- A row a write sends: only declared fields, each of its type, a string within its maxLength.
-- `fields` maps each field name to {"type": "string|integer|number|boolean", "maxLength": n} or
-- {"type": "list", "maxItems": n, "items": {<fields>}}, a list of objects checked by the same rules.
CREATE FUNCTION data.check_row(p_row jsonb, p_fields jsonb) RETURNS void
LANGUAGE plpgsql IMMUTABLE SET search_path = '' AS $$
DECLARE
  field text;
  value jsonb;
  spec  jsonb;
  item  jsonb;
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
        OR (spec ->> 'type' = 'list' AND jsonb_typeof(value) <> 'array')
        OR (spec ->> 'type' = 'integer' AND (jsonb_typeof(value) <> 'number'
            OR value::text !~ '^-?[0-9]{1,10}$'
            OR value::text::bigint NOT BETWEEN -2147483648 AND 2147483647)) THEN
      RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_row',
        DETAIL = format('%s must be %s', field, spec ->> 'type');
    END IF;
    IF spec ->> 'type' = 'list' THEN
      IF jsonb_array_length(value) > (spec ->> 'maxItems')::int THEN
        RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_row',
          DETAIL = format('%s has more than %s items', field, spec ->> 'maxItems');
      END IF;
      FOR item IN SELECT * FROM jsonb_array_elements(value) LOOP
        IF jsonb_typeof(item) <> 'object' THEN
          RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_row',
            DETAIL = format('every item of %s must be an object', field);
        END IF;
        PERFORM data.check_row(item, spec -> 'items');
      END LOOP;
    ELSIF spec ? 'maxLength' AND char_length(value #>> '{}') > (spec ->> 'maxLength')::int THEN
      RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_row',
        DETAIL = format('%s is longer than %s characters', field, spec ->> 'maxLength');
    END IF;
  END LOOP;
END
$$;

-- Case records (a service's application, keyed by its process instance id): the shared checks
-- of the generated get_, save_draft_, submit_, delete_draft_, facts_ and update_ functions.

CREATE FUNCTION data.check_case_id(p_case_id text) RETURNS text
LANGUAGE plpgsql IMMUTABLE SET search_path = '' AS $$
BEGIN
  IF p_case_id IS NULL OR char_length(p_case_id) NOT BETWEEN 1 AND 64 THEN
    RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_key', DETAIL = 'case_id is 1 to 64 characters.';
  END IF;
  RETURN p_case_id;
END
$$;

-- Every field in `p_required` is present and not null, and every string among them not blank.
CREATE FUNCTION data.check_required(p_row jsonb, p_required text[]) RETURNS void
LANGUAGE plpgsql IMMUTABLE SET search_path = '' AS $$
DECLARE
  field text;
BEGIN
  FOREACH field IN ARRAY p_required LOOP
    IF jsonb_typeof(p_row -> field) IS NULL OR jsonb_typeof(p_row -> field) = 'null'
        OR (jsonb_typeof(p_row -> field) = 'string' AND btrim(p_row ->> field) = '') THEN
      RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_row', DETAIL = format('%s is required', field);
    END IF;
  END LOOP;
END
$$;

-- What a submit is recorded under: the process definition and form, and who submitted it.
CREATE FUNCTION data.check_submit_meta(p_operation_id text, p_meta jsonb) RETURNS void
LANGUAGE plpgsql IMMUTABLE SET search_path = '' AS $$
BEGIN
  IF p_operation_id IS NULL OR char_length(p_operation_id) NOT BETWEEN 1 AND 64 THEN
    RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_meta', DETAIL = 'operation_id is 1 to 64 characters.';
  END IF;
  BEGIN
    PERFORM data.check_row(p_meta, '{"processDefinitionKey": {"type": "string", "maxLength": 255},
      "processDefinitionVersion": {"type": "integer"}, "formId": {"type": "string", "maxLength": 255},
      "submittedBy": {"type": "string", "maxLength": 255}}');
    PERFORM data.check_required(p_meta,
      ARRAY['processDefinitionKey', 'processDefinitionVersion', 'formId', 'submittedBy']);
  EXCEPTION WHEN SQLSTATE 'PT400' THEN
    RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_meta', DETAIL = SQLERRM;
  END;
END
$$;

-- A parties list with ids p1, p2, ... by position; any partyId the caller sent is replaced.
CREATE FUNCTION data.with_party_ids(p_list jsonb) RETURNS jsonb
LANGUAGE sql IMMUTABLE SET search_path = '' AS $$
  SELECT CASE WHEN p_list IS NULL OR jsonb_typeof(p_list) <> 'array' THEN p_list ELSE
    (SELECT COALESCE(jsonb_agg((e - 'partyId') || jsonb_build_object('partyId', 'p' || i) ORDER BY i),
                     '[]'::jsonb)
     FROM jsonb_array_elements(p_list) WITH ORDINALITY AS t(e, i)) END
$$;

-- The fact rule "party ids of <list>": [{"partyId": "p1"}, ...], nothing else of a party.
CREATE FUNCTION data.party_ids(p_list jsonb) RETURNS jsonb
LANGUAGE sql IMMUTABLE SET search_path = '' AS $$
  SELECT COALESCE((SELECT jsonb_agg(jsonb_build_object('partyId', e ->> 'partyId') ORDER BY i)
                   FROM jsonb_array_elements(p_list) WITH ORDINALITY AS t(e, i)), '[]'::jsonb)
$$;

-- The fact rule "<field> is an email".
CREATE FUNCTION data.is_email(p_value text) RETURNS boolean
LANGUAGE sql IMMUTABLE SET search_path = '' AS $$
  SELECT COALESCE(p_value ~ '^[^@[:space:]]+@[^@[:space:]]+\.[^@[:space:]]+$', false)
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

-- The certificate register: every certificate issued, for any service, and whether it still holds.
-- The token opens the public verification page and is looked up by its hash.
CREATE TABLE data.certificates (
  case_id          varchar(64)  NOT NULL,
  token            varchar(22)  NOT NULL,
  token_hash       bytea        NOT NULL GENERATED ALWAYS AS (sha256(token::bytea)) STORED,
  service_key      varchar(255) NOT NULL,
  number           varchar(64)  NOT NULL,
  subject          varchar(500) NOT NULL,
  rosette_seed     varchar(64)  NOT NULL,
  issued_on        date         NOT NULL DEFAULT current_date,
  status           varchar(10)  NOT NULL DEFAULT 'valid' CHECK (status IN ('valid', 'withdrawn')),
  withdrawn_at     timestamptz,
  withdrawn_by     varchar(255),
  withdrawn_reason varchar(500),
  PRIMARY KEY (case_id),
  UNIQUE (token_hash),
  CHECK (num_nonnulls(withdrawn_at, withdrawn_by, withdrawn_reason)
      = CASE status WHEN 'withdrawn' THEN 3 ELSE 0 END)
);

-- 128 random bits as 22 base64url characters. One UUID has only 122 random bits, so two are hashed.
CREATE FUNCTION data.new_certificate_token() RETURNS text
LANGUAGE sql VOLATILE SET search_path = '' AS $$
  SELECT rtrim(translate(encode(substring(
    sha256(uuid_send(gen_random_uuid()) || uuid_send(gen_random_uuid())) from 1 for 16),
    'base64'), '+/', '-_'), '=')
$$;

-- An entry as the back office sees it, without the token.
CREATE FUNCTION data.certificates_json(c data.certificates) RETURNS jsonb
LANGUAGE sql STABLE SET search_path = '' AS $$
  SELECT jsonb_build_object(
    'number', c.number,
    'subject', c.subject,
    'issuedOn', c.issued_on,
    'status', c.status,
    'withdrawnAt', c.withdrawn_at,
    'withdrawnBy', c.withdrawn_by,
    'withdrawnReason', c.withdrawn_reason)
$$;

CREATE FUNCTION api.issue_certificate(case_id text, "row" jsonb) RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  k text := data.check_case_id(issue_certificate.case_id);
  r jsonb := issue_certificate."row";
  stored data.certificates;
BEGIN
  PERFORM data.check_row(r, '{"serviceKey": {"type": "string", "maxLength": 255},
    "number": {"type": "string", "maxLength": 64},
    "subject": {"type": "string", "maxLength": 500},
    "rosetteSeed": {"type": "string", "maxLength": 64}}');
  PERFORM data.check_required(r, ARRAY['serviceKey', 'number', 'subject', 'rosetteSeed']);
  INSERT INTO data.certificates (case_id, token, service_key, number, subject, rosette_seed)
  VALUES (k, data.new_certificate_token(), r ->> 'serviceKey', r ->> 'number', r ->> 'subject',
      r ->> 'rosetteSeed')
  ON CONFLICT ON CONSTRAINT certificates_pkey DO NOTHING;
  SELECT * INTO STRICT stored FROM data.certificates c WHERE c.case_id = k;
  RETURN jsonb_build_object(
    'token', stored.token, 'number', stored.number, 'issuedOn', stored.issued_on);
END
$$;

CREATE FUNCTION api.verify_certificate(token text) RETURNS jsonb
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  hit data.certificates;
BEGIN
  SELECT * INTO hit FROM data.certificates c
  WHERE c.token_hash = sha256(convert_to(verify_certificate.token, 'UTF8'));
  IF NOT FOUND THEN
    RAISE SQLSTATE 'PT404' USING MESSAGE = 'not_found';
  END IF;
  RETURN jsonb_build_object(
    'status', hit.status,
    'serviceKey', hit.service_key,
    'number', hit.number,
    'subject', hit.subject,
    'issuedOn', hit.issued_on,
    'withdrawnOn', hit.withdrawn_at::date,
    'rosetteSeed', hit.rosette_seed);
END
$$;

CREATE FUNCTION api.get_certificate(case_id text) RETURNS jsonb
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  hit data.certificates;
BEGIN
  SELECT * INTO hit FROM data.certificates c WHERE c.case_id = get_certificate.case_id;
  IF NOT FOUND THEN
    RAISE SQLSTATE 'PT404' USING MESSAGE = 'not_found';
  END IF;
  RETURN data.certificates_json(hit);
END
$$;

CREATE FUNCTION api.withdraw_certificate(case_id text, "by" text, reason text) RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  k text := data.check_case_id(withdraw_certificate.case_id);
  who text := withdraw_certificate."by";
  why text := withdraw_certificate.reason;
  stored data.certificates;
BEGIN
  IF who IS NULL OR who !~ '[^[:space:]]' OR char_length(who) > 255 THEN
    RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_key', DETAIL = 'by is 1 to 255 characters.';
  END IF;
  IF why IS NULL OR why !~ '[^[:space:]]' OR char_length(why) > 500 THEN
    RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_reason', DETAIL = 'reason is 1 to 500 characters.';
  END IF;
  UPDATE data.certificates c
  SET status = 'withdrawn', withdrawn_at = now(), withdrawn_by = who, withdrawn_reason = why
  WHERE c.case_id = k AND c.status = 'valid'
  RETURNING * INTO stored;
  IF FOUND THEN
    RETURN data.certificates_json(stored);
  END IF;
  IF EXISTS (SELECT 1 FROM data.certificates c WHERE c.case_id = k) THEN
    RAISE SQLSTATE 'PT409' USING MESSAGE = 'withdrawn';
  END IF;
  RAISE SQLSTATE 'PT404' USING MESSAGE = 'not_found';
END
$$;

COMMENT ON FUNCTION api.issue_certificate(text, jsonb) IS
  'Register a certificate
Answers its token, number and issue date; a case that already has one gets it back unchanged. 400 invalid_row, invalid_key.';
COMMENT ON FUNCTION api.verify_certificate(text) IS
  'Check a certificate by its token
Answers only what the public page shows. 404 not_found.';
COMMENT ON FUNCTION api.get_certificate(text) IS
  'Certificate of a case
The entry without its token. 404 not_found.';
COMMENT ON FUNCTION api.withdraw_certificate(text, text, text) IS
  'Withdraw a certificate
Final. 400 invalid_key, invalid_reason; 404 not_found; 409 withdrawn when it already is.';

REVOKE EXECUTE ON FUNCTION
    api.issue_certificate(text, jsonb),
    api.verify_certificate(text),
    api.get_certificate(text),
    api.withdraw_certificate(text, text, text)
  FROM PUBLIC;
GRANT EXECUTE ON FUNCTION api.issue_certificate(text, jsonb) TO registry_engine;
GRANT EXECUTE ON FUNCTION
    api.verify_certificate(text),
    api.get_certificate(text),
    api.withdraw_certificate(text, text, text)
  TO registry_backend;

REVOKE EXECUTE ON ALL FUNCTIONS IN SCHEMA data FROM PUBLIC;

COMMENT ON SCHEMA api IS
  'Domain registry. list_<entity>, lookup_<entity>, upsert_<entity> and increment_<entity> per declared operation; get_, save_draft_, submit_, delete_draft_, facts_ and update_<entity> per case record; issue_, verify_, get_ and withdraw_certificate for the certificate register.';
