-- Generated from docs/business/services/business-registration/data/business-applications.md by the
-- service-builder skill (step 9b). Do not hand-edit: change the spec and regenerate, which
-- rewrites this file. Part of the V1 baseline, so a changed file needs a fresh database.

CREATE TABLE data.business_applications (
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
  company_name               varchar(200),
  share_capital              double precision,
  board_members              jsonb,
  applicant_age              integer,
  applicant_residency        varchar(20),
  additional_founders        jsonb,
  applicant_first_name       varchar(100),
  applicant_last_name        varchar(100),
  applicant_email            varchar(254),
  fee_amount                 double precision,
  fee_currency               varchar(3),
  fee_version                varchar(40),
  outcome                    varchar(20),
  PRIMARY KEY (case_id)
);

CREATE FUNCTION data.business_applications_json(v data.business_applications) RETURNS jsonb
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
    'companyName', v.company_name,
    'shareCapital', v.share_capital,
    'boardMembers', v.board_members,
    'applicantAge', v.applicant_age,
    'applicantResidency', v.applicant_residency,
    'additionalFounders', v.additional_founders,
    'applicantFirstName', v.applicant_first_name,
    'applicantLastName', v.applicant_last_name,
    'applicantEmail', v.applicant_email,
    'feeAmount', v.fee_amount,
    'feeCurrency', v.fee_currency,
    'feeVersion', v.fee_version,
    'outcome', v.outcome)
$$;

CREATE FUNCTION api.get_business_applications(case_id text) RETURNS jsonb
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  hit data.business_applications;
BEGIN
  SELECT * INTO hit FROM data.business_applications v WHERE v.case_id = get_business_applications.case_id;
  IF NOT FOUND THEN
    RAISE SQLSTATE 'PT404' USING MESSAGE = 'not_found';
  END IF;
  RETURN data.business_applications_json(hit);
END
$$;

CREATE FUNCTION api.save_draft_business_applications(case_id text, "row" jsonb) RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  k text := data.check_case_id(save_draft_business_applications.case_id);
  r jsonb := save_draft_business_applications."row";
  stored data.business_applications;
BEGIN
  PERFORM data.check_row(r, '{"companyName": {"type": "string", "maxLength": 200},
    "shareCapital": {"type": "number"},
    "boardMembers": {"type": "list", "maxItems": 20, "items": {"firstName": {"type": "string", "maxLength": 100},
      "lastName": {"type": "string", "maxLength": 100},
      "personalCode": {"type": "string", "maxLength": 11}}},
    "applicantAge": {"type": "integer"},
    "applicantResidency": {"type": "string", "maxLength": 20},
    "additionalFounders": {"type": "list", "maxItems": 20, "items": {"name": {"type": "string", "maxLength": 200},
      "email": {"type": "string", "maxLength": 254}, "partyId": {"type": "string", "maxLength": 10}}}}');
  INSERT INTO data.business_applications AS t (case_id, draft) VALUES (k, r)
  ON CONFLICT ON CONSTRAINT business_applications_pkey DO UPDATE SET draft = excluded.draft, updated_at = now()
  RETURNING * INTO stored;
  RETURN data.business_applications_json(stored);
END
$$;

CREATE FUNCTION api.submit_business_applications(case_id text, operation_id text, meta jsonb, "row" jsonb)
RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  k text := data.check_case_id(submit_business_applications.case_id);
  op text := submit_business_applications.operation_id;
  m jsonb := submit_business_applications.meta;
  r jsonb := submit_business_applications."row";
  stored data.business_applications;
BEGIN
  PERFORM data.check_submit_meta(op, m);
  PERFORM data.check_row(r, '{"companyName": {"type": "string", "maxLength": 200},
    "shareCapital": {"type": "number"},
    "boardMembers": {"type": "list", "maxItems": 20, "items": {"firstName": {"type": "string", "maxLength": 100},
      "lastName": {"type": "string", "maxLength": 100},
      "personalCode": {"type": "string", "maxLength": 11}}},
    "applicantAge": {"type": "integer"},
    "applicantResidency": {"type": "string", "maxLength": 20},
    "additionalFounders": {"type": "list", "maxItems": 20, "items": {"name": {"type": "string", "maxLength": 200},
      "email": {"type": "string", "maxLength": 254}, "partyId": {"type": "string", "maxLength": 10}}}}');
  PERFORM data.check_required(r, ARRAY['companyName', 'shareCapital', 'boardMembers', 'applicantAge']);
  r := jsonb_set(r, '{additionalFounders}', COALESCE(data.with_party_ids(r -> 'additionalFounders'), 'null'::jsonb));
  INSERT INTO data.business_applications AS t (case_id, status, operation_id, process_definition_key,
      process_definition_version, form_id, submitted_by, submitted_at, draft,
      company_name, share_capital, board_members, applicant_age, applicant_residency,
      additional_founders)
  VALUES (k, 'submitted', op, m ->> 'processDefinitionKey',
      (m ->> 'processDefinitionVersion')::integer, m ->> 'formId', m ->> 'submittedBy', now(), NULL,
      r ->> 'companyName', (r ->> 'shareCapital')::double precision, r -> 'boardMembers',
      (r ->> 'applicantAge')::integer, r ->> 'applicantResidency',
      NULLIF(r -> 'additionalFounders', 'null'::jsonb))
  ON CONFLICT ON CONSTRAINT business_applications_pkey DO UPDATE SET
    status = excluded.status,
    operation_id = excluded.operation_id,
    process_definition_key = excluded.process_definition_key,
    process_definition_version = excluded.process_definition_version,
    form_id = excluded.form_id,
    submitted_by = excluded.submitted_by,
    submitted_at = excluded.submitted_at,
    draft = NULL,
    updated_at = now(),
    company_name = excluded.company_name,
    share_capital = excluded.share_capital,
    board_members = excluded.board_members,
    applicant_age = excluded.applicant_age,
    applicant_residency = excluded.applicant_residency,
    additional_founders = excluded.additional_founders
  WHERE t.facts_operation_id IS DISTINCT FROM excluded.operation_id
  RETURNING * INTO stored;
  IF NOT FOUND THEN
    RAISE SQLSTATE 'PT409' USING MESSAGE = 'consumed';
  END IF;
  RETURN data.business_applications_json(stored);
END
$$;

CREATE FUNCTION api.delete_draft_business_applications(case_id text) RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  removed data.business_applications;
BEGIN
  DELETE FROM data.business_applications v
  WHERE v.case_id = delete_draft_business_applications.case_id AND v.status = 'draft'
  RETURNING * INTO removed;
  IF FOUND THEN
    RETURN jsonb_build_object('caseId', removed.case_id, 'deleted', true);
  END IF;
  IF EXISTS (SELECT 1 FROM data.business_applications v WHERE v.case_id = delete_draft_business_applications.case_id) THEN
    RAISE SQLSTATE 'PT409' USING MESSAGE = 'submitted';
  END IF;
  RAISE SQLSTATE 'PT404' USING MESSAGE = 'not_found';
END
$$;

CREATE FUNCTION api.facts_business_applications(case_id text) RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  v data.business_applications;
BEGIN
  UPDATE data.business_applications t SET facts_operation_id = t.operation_id
  WHERE t.case_id = facts_business_applications.case_id AND t.status = 'submitted'
  RETURNING * INTO v;
  IF NOT FOUND THEN
    RAISE SQLSTATE 'PT404' USING MESSAGE = 'not_found';
  END IF;
  RETURN jsonb_build_object(
    'caseId', v.case_id,
    'shareCapital', v.share_capital,
    'applicantAdult', CASE WHEN v.applicant_age IS NULL THEN NULL ELSE v.applicant_age >= 18 END,
    'applicantResidency', COALESCE(NULLIF(v.applicant_residency, ''), 'citizen'),
    'applicantHasEmail', data.is_email(v.applicant_email),
    'additionalFounders', data.party_ids(v.additional_founders));
END
$$;

CREATE FUNCTION api.update_business_applications(case_id text, "row" jsonb) RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  k text := data.check_case_id(update_business_applications.case_id);
  r jsonb := update_business_applications."row";
  stored data.business_applications;
BEGIN
  PERFORM data.check_row(r, '{"applicantFirstName": {"type": "string", "maxLength": 100},
    "applicantLastName": {"type": "string", "maxLength": 100},
    "applicantEmail": {"type": "string", "maxLength": 254},
    "feeAmount": {"type": "number"},
    "feeCurrency": {"type": "string", "maxLength": 3},
    "feeVersion": {"type": "string", "maxLength": 40},
    "outcome": {"type": "string", "maxLength": 20}}');
  INSERT INTO data.business_applications AS t (case_id, applicant_first_name, applicant_last_name,
      applicant_email, fee_amount, fee_currency, fee_version, outcome)
  VALUES (k, r ->> 'applicantFirstName', r ->> 'applicantLastName', r ->> 'applicantEmail',
      (r ->> 'feeAmount')::double precision, r ->> 'feeCurrency', r ->> 'feeVersion',
      r ->> 'outcome')
  ON CONFLICT ON CONSTRAINT business_applications_pkey DO UPDATE SET
    applicant_first_name = CASE WHEN r ? 'applicantFirstName' THEN r ->> 'applicantFirstName' ELSE t.applicant_first_name END,
    applicant_last_name = CASE WHEN r ? 'applicantLastName' THEN r ->> 'applicantLastName' ELSE t.applicant_last_name END,
    applicant_email = CASE WHEN r ? 'applicantEmail' THEN r ->> 'applicantEmail' ELSE t.applicant_email END,
    fee_amount = CASE WHEN r ? 'feeAmount' THEN (r ->> 'feeAmount')::double precision ELSE t.fee_amount END,
    fee_currency = CASE WHEN r ? 'feeCurrency' THEN r ->> 'feeCurrency' ELSE t.fee_currency END,
    fee_version = CASE WHEN r ? 'feeVersion' THEN r ->> 'feeVersion' ELSE t.fee_version END,
    outcome = CASE WHEN r ? 'outcome' THEN r ->> 'outcome' ELSE t.outcome END,
    updated_at = now()
  RETURNING * INTO stored;
  RETURN data.business_applications_json(stored);
END
$$;

COMMENT ON FUNCTION api.get_business_applications(text) IS
  'Case record of a business application
The submitted fields, the fixed columns and the draft. 404 not_found when there is no row.';
COMMENT ON FUNCTION api.save_draft_business_applications(text, jsonb) IS
  'Save a draft of a business application
Stores the form-written fields sent as the draft, checking types and lengths only. 400 invalid_row, invalid_key.';
COMMENT ON FUNCTION api.submit_business_applications(text, text, jsonb, jsonb) IS
  'Submit a business application
Stores the form-written fields, assigns party ids, marks the record submitted and clears the draft. 400 invalid_row, invalid_key, invalid_meta; 409 consumed when the engine has already read the facts of this operation id.';
COMMENT ON FUNCTION api.delete_draft_business_applications(text) IS
  'Delete a draft business application
Deletes a record that was never submitted. 404 not_found, 409 submitted.';
COMMENT ON FUNCTION api.facts_business_applications(text) IS
  'Routing facts of a business application
Marks the submission consumed and answers the declared facts of the submitted values. 404 not_found when nothing has been submitted.';
COMMENT ON FUNCTION api.update_business_applications(text, jsonb) IS
  'Record owner and engine fields of a business application
Inserts or updates only the fields sent among those written by the owner or the engine. 400 invalid_row, invalid_key.';

REVOKE EXECUTE ON FUNCTION
    data.business_applications_json(data.business_applications),
    api.get_business_applications(text),
    api.save_draft_business_applications(text, jsonb),
    api.submit_business_applications(text, text, jsonb, jsonb),
    api.delete_draft_business_applications(text),
    api.facts_business_applications(text),
    api.update_business_applications(text, jsonb)
  FROM PUBLIC;
GRANT EXECUTE ON FUNCTION api.get_business_applications(text) TO registry_backend, registry_engine;
GRANT EXECUTE ON FUNCTION
    api.save_draft_business_applications(text, jsonb),
    api.submit_business_applications(text, text, jsonb, jsonb),
    api.delete_draft_business_applications(text)
  TO registry_backend;
GRANT EXECUTE ON FUNCTION
    api.facts_business_applications(text),
    api.update_business_applications(text, jsonb)
  TO registry_engine;
