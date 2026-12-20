-- A case record written exactly as the service-builder skill (step 9b) generates one, for a
-- spec with every field kind and fact rule: entity `test-cases` of process `testCases`, fields
-- written by form `case-form` (title, amount, members, age, region, cosigners as parties), by
-- the owner (ownerFirstName, ownerEmail) and by the engine (fee, outcome). run-tests.sh applies
-- it as the owner after the migrations.

CREATE TABLE data.test_cases (
  case_id                    varchar(64)      NOT NULL,
  status                     varchar(10)      NOT NULL DEFAULT 'draft'
                             CHECK (status IN ('draft', 'submitted')),
  operation_id               varchar(64),
  facts_operation_id         varchar(64),
  process_definition_key     varchar(255),
  process_definition_version integer,
  form_id                    varchar(255),
  submitted_by               varchar(255),
  submitted_at               timestamptz,
  draft                      jsonb,
  created_at                 timestamptz      NOT NULL DEFAULT now(),
  updated_at                 timestamptz      NOT NULL DEFAULT now(),
  title                      varchar(100),
  amount                     double precision,
  members                    jsonb,
  age                        integer,
  region                     varchar(20),
  cosigners                  jsonb,
  owner_first_name           varchar(100),
  owner_email                varchar(254),
  fee                        double precision,
  outcome                    varchar(20),
  PRIMARY KEY (case_id)
);

CREATE FUNCTION data.test_cases_json(v data.test_cases) RETURNS jsonb
LANGUAGE sql STABLE SET search_path = '' AS $$
  SELECT jsonb_build_object(
    'caseId', v.case_id,
    'status', v.status,
    'operationId', v.operation_id,
    'factsOperationId', v.facts_operation_id,
    'processDefinitionKey', v.process_definition_key,
    'processDefinitionVersion', v.process_definition_version,
    'formId', v.form_id,
    'submittedBy', v.submitted_by,
    'submittedAt', v.submitted_at,
    'draft', v.draft,
    'createdAt', v.created_at,
    'updatedAt', v.updated_at,
    'title', v.title,
    'amount', v.amount,
    'members', v.members,
    'age', v.age,
    'region', v.region,
    'cosigners', v.cosigners,
    'ownerFirstName', v.owner_first_name,
    'ownerEmail', v.owner_email,
    'fee', v.fee,
    'outcome', v.outcome)
$$;

CREATE FUNCTION api.get_test_cases(case_id text) RETURNS jsonb
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  hit data.test_cases;
BEGIN
  SELECT * INTO hit FROM data.test_cases v WHERE v.case_id = get_test_cases.case_id;
  IF NOT FOUND THEN
    RAISE SQLSTATE 'PT404' USING MESSAGE = 'not_found';
  END IF;
  RETURN data.test_cases_json(hit);
END
$$;

CREATE FUNCTION api.save_draft_test_cases(case_id text, "row" jsonb) RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  k text := data.check_case_id(save_draft_test_cases.case_id);
  r jsonb := save_draft_test_cases."row";
  stored data.test_cases;
BEGIN
  PERFORM data.check_row(r, '{"title": {"type": "string", "maxLength": 100},
    "amount": {"type": "number"},
    "members": {"type": "list", "maxItems": 5, "items": {"firstName": {"type": "string", "maxLength": 50},
      "code": {"type": "string", "maxLength": 11}}},
    "age": {"type": "integer"},
    "region": {"type": "string", "maxLength": 20},
    "cosigners": {"type": "list", "maxItems": 5, "items": {"name": {"type": "string", "maxLength": 100},
      "email": {"type": "string", "maxLength": 254}, "partyId": {"type": "string", "maxLength": 10}}}}');
  INSERT INTO data.test_cases AS t (case_id, draft) VALUES (k, r)
  ON CONFLICT ON CONSTRAINT test_cases_pkey DO UPDATE SET draft = excluded.draft, updated_at = now()
  RETURNING * INTO stored;
  RETURN data.test_cases_json(stored);
END
$$;

CREATE FUNCTION api.submit_test_cases(case_id text, operation_id text, meta jsonb, "row" jsonb)
RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  k text := data.check_case_id(submit_test_cases.case_id);
  op text := submit_test_cases.operation_id;
  m jsonb := submit_test_cases.meta;
  r jsonb := submit_test_cases."row";
  stored data.test_cases;
BEGIN
  PERFORM data.check_submit_meta(op, m);
  PERFORM data.check_row(r, '{"title": {"type": "string", "maxLength": 100},
    "amount": {"type": "number"},
    "members": {"type": "list", "maxItems": 5, "items": {"firstName": {"type": "string", "maxLength": 50},
      "code": {"type": "string", "maxLength": 11}}},
    "age": {"type": "integer"},
    "region": {"type": "string", "maxLength": 20},
    "cosigners": {"type": "list", "maxItems": 5, "items": {"name": {"type": "string", "maxLength": 100},
      "email": {"type": "string", "maxLength": 254}, "partyId": {"type": "string", "maxLength": 10}}}}');
  PERFORM data.check_required(r, ARRAY['title', 'amount', 'members', 'age']);
  r := jsonb_set(r, '{cosigners}', COALESCE(data.with_party_ids(r -> 'cosigners'), 'null'::jsonb));
  INSERT INTO data.test_cases AS t (case_id, status, operation_id, process_definition_key,
      process_definition_version, form_id, submitted_by, submitted_at, draft,
      title, amount, members, age, region, cosigners)
  VALUES (k, 'submitted', op, m ->> 'processDefinitionKey',
      (m ->> 'processDefinitionVersion')::integer, m ->> 'formId', m ->> 'submittedBy', now(), NULL,
      r ->> 'title', (r ->> 'amount')::double precision, r -> 'members', (r ->> 'age')::integer,
      r ->> 'region', NULLIF(r -> 'cosigners', 'null'::jsonb))
  ON CONFLICT ON CONSTRAINT test_cases_pkey DO UPDATE SET
    status = excluded.status,
    operation_id = excluded.operation_id,
    process_definition_key = excluded.process_definition_key,
    process_definition_version = excluded.process_definition_version,
    form_id = excluded.form_id,
    submitted_by = excluded.submitted_by,
    submitted_at = excluded.submitted_at,
    draft = NULL,
    updated_at = now(),
    title = excluded.title,
    amount = excluded.amount,
    members = excluded.members,
    age = excluded.age,
    region = excluded.region,
    cosigners = excluded.cosigners
  WHERE t.facts_operation_id IS DISTINCT FROM excluded.operation_id
  RETURNING * INTO stored;
  IF NOT FOUND THEN
    RAISE SQLSTATE 'PT409' USING MESSAGE = 'consumed';
  END IF;
  RETURN data.test_cases_json(stored);
END
$$;

CREATE FUNCTION api.delete_draft_test_cases(case_id text) RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  removed data.test_cases;
BEGIN
  DELETE FROM data.test_cases v
  WHERE v.case_id = delete_draft_test_cases.case_id AND v.status = 'draft'
  RETURNING * INTO removed;
  IF FOUND THEN
    RETURN jsonb_build_object('caseId', removed.case_id, 'deleted', true);
  END IF;
  IF EXISTS (SELECT 1 FROM data.test_cases v WHERE v.case_id = delete_draft_test_cases.case_id) THEN
    RAISE SQLSTATE 'PT409' USING MESSAGE = 'submitted';
  END IF;
  RAISE SQLSTATE 'PT404' USING MESSAGE = 'not_found';
END
$$;

CREATE FUNCTION api.facts_test_cases(case_id text) RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  v data.test_cases;
BEGIN
  UPDATE data.test_cases t SET facts_operation_id = t.operation_id
  WHERE t.case_id = facts_test_cases.case_id AND t.status = 'submitted'
  RETURNING * INTO v;
  IF NOT FOUND THEN
    RAISE SQLSTATE 'PT404' USING MESSAGE = 'not_found';
  END IF;
  RETURN jsonb_build_object(
    'caseId', v.case_id,
    'amount', v.amount,
    'adult', CASE WHEN v.age IS NULL THEN NULL ELSE v.age >= 18 END,
    'region', COALESCE(NULLIF(v.region, ''), 'home'),
    'ownerHasEmail', data.is_email(v.owner_email),
    'cosigners', data.party_ids(v.cosigners),
    'memberCount', COALESCE(jsonb_array_length(v.members), 0));
END
$$;

CREATE FUNCTION api.update_test_cases(case_id text, "row" jsonb) RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  k text := data.check_case_id(update_test_cases.case_id);
  r jsonb := update_test_cases."row";
  stored data.test_cases;
BEGIN
  PERFORM data.check_row(r, '{"ownerFirstName": {"type": "string", "maxLength": 100},
    "ownerEmail": {"type": "string", "maxLength": 254},
    "fee": {"type": "number"},
    "outcome": {"type": "string", "maxLength": 20}}');
  INSERT INTO data.test_cases AS t (case_id, owner_first_name, owner_email, fee, outcome)
  VALUES (k, r ->> 'ownerFirstName', r ->> 'ownerEmail', (r ->> 'fee')::double precision,
      r ->> 'outcome')
  ON CONFLICT ON CONSTRAINT test_cases_pkey DO UPDATE SET
    owner_first_name = CASE WHEN r ? 'ownerFirstName' THEN r ->> 'ownerFirstName' ELSE t.owner_first_name END,
    owner_email = CASE WHEN r ? 'ownerEmail' THEN r ->> 'ownerEmail' ELSE t.owner_email END,
    fee = CASE WHEN r ? 'fee' THEN (r ->> 'fee')::double precision ELSE t.fee END,
    outcome = CASE WHEN r ? 'outcome' THEN r ->> 'outcome' ELSE t.outcome END,
    updated_at = now()
  RETURNING * INTO stored;
  RETURN data.test_cases_json(stored);
END
$$;

COMMENT ON FUNCTION api.get_test_cases(text) IS
  'Case record of a test case
The submitted fields, the fixed columns and the draft. 404 not_found when there is no row.';
COMMENT ON FUNCTION api.save_draft_test_cases(text, jsonb) IS
  'Save a draft of a test case
Stores the form-written fields sent as the draft, checking types and lengths only. 400 invalid_row, invalid_key.';
COMMENT ON FUNCTION api.submit_test_cases(text, text, jsonb, jsonb) IS
  'Submit a test case
Stores the form-written fields, assigns party ids, marks the record submitted and clears the draft. 400 invalid_row, invalid_key, invalid_meta; 409 consumed when the engine has already read the facts of this operation id.';
COMMENT ON FUNCTION api.delete_draft_test_cases(text) IS
  'Delete a draft test case
Deletes a record that was never submitted. 404 not_found, 409 submitted.';
COMMENT ON FUNCTION api.facts_test_cases(text) IS
  'Routing facts of a test case
Marks the submission consumed and answers the declared facts of the submitted values. 404 not_found when nothing has been submitted.';
COMMENT ON FUNCTION api.update_test_cases(text, jsonb) IS
  'Record owner and engine fields of a test case
Inserts or updates only the fields sent among those written by the owner or the engine. 400 invalid_row, invalid_key.';

REVOKE EXECUTE ON FUNCTION
    data.test_cases_json(data.test_cases),
    api.get_test_cases(text),
    api.save_draft_test_cases(text, jsonb),
    api.submit_test_cases(text, text, jsonb, jsonb),
    api.delete_draft_test_cases(text),
    api.facts_test_cases(text),
    api.update_test_cases(text, jsonb)
  FROM PUBLIC;
GRANT EXECUTE ON FUNCTION api.get_test_cases(text) TO registry_backend, registry_engine;
GRANT EXECUTE ON FUNCTION
    api.save_draft_test_cases(text, jsonb),
    api.submit_test_cases(text, text, jsonb, jsonb),
    api.delete_draft_test_cases(text)
  TO registry_backend;
GRANT EXECUTE ON FUNCTION
    api.facts_test_cases(text),
    api.update_test_cases(text, jsonb)
  TO registry_engine;
