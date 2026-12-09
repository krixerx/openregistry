-- The person registry: one record per personal code, with names, contacts and a change log.
-- Runs as the database owner `persons`. Tables live in the private schema `registry`; PostgREST
-- serves only the functions in `api`, as the role `persons_api`, which owns nothing and may only
-- execute them. A deployment adapts the model here; the `api` functions are the contract the
-- Patchbay person integration is mapped to, so their parameters change only with that package.

CREATE SCHEMA registry;
CREATE SCHEMA api;

CREATE TABLE registry.person (
  id            uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
  personal_code text        NOT NULL,
  given_name    text        NOT NULL,
  family_name   text        NOT NULL,
  created_at    timestamptz NOT NULL DEFAULT now(),
  updated_at    timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT person_personal_code_unique UNIQUE (personal_code),
  CONSTRAINT person_personal_code_format CHECK (personal_code ~ '^[A-Z0-9]{11}$'),
  CONSTRAINT person_given_name_length CHECK (char_length(btrim(given_name)) BETWEEN 1 AND 100),
  CONSTRAINT person_family_name_length CHECK (char_length(btrim(family_name)) BETWEEN 1 AND 100)
);

CREATE TABLE registry.contact (
  id         uuid    PRIMARY KEY DEFAULT gen_random_uuid(),
  person_id  uuid    NOT NULL REFERENCES registry.person (id) ON DELETE CASCADE,
  position   integer NOT NULL,
  kind       text    NOT NULL,
  value      text    NOT NULL,
  relation   text    NOT NULL,
  name       text,
  is_primary boolean NOT NULL DEFAULT false,
  CONSTRAINT contact_kind CHECK (kind IN ('mobile', 'phone', 'email')),
  CONSTRAINT contact_relation CHECK (relation IN ('self', 'relative', 'representative', 'other')),
  CONSTRAINT contact_email_format CHECK (kind <> 'email' OR value ~ '^[^@[:space:]]{1,64}@[^@[:space:]]+\.[^@[:space:]]+$'),
  CONSTRAINT contact_phone_format CHECK (kind = 'email' OR value ~ '^\+?[0-9][0-9 ()-]{4,24}$'),
  CONSTRAINT contact_value_length CHECK (char_length(value) <= 254),
  CONSTRAINT contact_name_for_others CHECK (
    (relation = 'self' AND name IS NULL)
    OR (relation <> 'self' AND name IS NOT NULL AND char_length(btrim(name)) BETWEEN 1 AND 200))
);

CREATE INDEX contact_person ON registry.contact (person_id, position);
CREATE UNIQUE INDEX contact_one_primary_per_kind ON registry.contact (person_id, kind) WHERE is_primary;

-- No foreign key: the log outlives what it describes.
CREATE TABLE registry.change_log (
  id          bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  person_id   uuid        NOT NULL,
  changed_at  timestamptz NOT NULL DEFAULT now(),
  acting_user text        NOT NULL,
  action      text        NOT NULL,
  before      jsonb,
  after       jsonb       NOT NULL,
  CONSTRAINT change_log_acting_user CHECK (char_length(btrim(acting_user)) BETWEEN 1 AND 100),
  CONSTRAINT change_log_action CHECK (action IN ('create_person', 'update_names', 'put_contacts'))
);

CREATE INDEX change_log_person ON registry.change_log (person_id, changed_at);

-- The person as the API returns it, and as the change log records it.
CREATE FUNCTION registry.person_json(p_person_id uuid) RETURNS jsonb
LANGUAGE sql STABLE SET search_path = '' AS $$
  SELECT jsonb_build_object(
    'id', p.id,
    'personal_code', p.personal_code,
    'given_name', p.given_name,
    'family_name', p.family_name,
    'contacts', COALESCE((
      SELECT jsonb_agg(jsonb_build_object(
          'kind', c.kind, 'value', c.value, 'relation', c.relation,
          'name', c.name, 'primary', c.is_primary)
        ORDER BY c.position)
      FROM registry.contact c WHERE c.person_id = p.id), '[]'::jsonb))
  FROM registry.person p WHERE p.id = p_person_id
$$;

CREATE FUNCTION registry.normalized_code(p_personal_code text) RETURNS text
LANGUAGE plpgsql IMMUTABLE SET search_path = '' AS $$
DECLARE
  code text := upper(btrim(COALESCE(p_personal_code, '')));
BEGIN
  IF code !~ '^[A-Z0-9]{11}$' THEN
    RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_personal_code',
      DETAIL = 'A personal code is 11 letters or digits.';
  END IF;
  RETURN code;
END
$$;

CREATE FUNCTION registry.require_acting_user(p_acting_user text) RETURNS text
LANGUAGE plpgsql IMMUTABLE SET search_path = '' AS $$
BEGIN
  IF char_length(btrim(COALESCE(p_acting_user, ''))) NOT BETWEEN 1 AND 100 THEN
    RAISE SQLSTATE 'PT400' USING MESSAGE = 'acting_user_required';
  END IF;
  RETURN btrim(p_acting_user);
END
$$;

-- Replaces the person's contacts with the given list. A list that breaks a rule is refused whole.
CREATE FUNCTION registry.replace_contacts(p_person_id uuid, p_contacts jsonb) RETURNS void
LANGUAGE plpgsql SET search_path = '' AS $$
BEGIN
  IF p_contacts IS NULL OR jsonb_typeof(p_contacts) <> 'array' THEN
    RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_contacts', DETAIL = 'contacts must be a list.';
  END IF;
  IF EXISTS (
      SELECT 1 FROM jsonb_array_elements(p_contacts) e
      WHERE COALESCE((e ->> 'primary')::boolean, false)
      GROUP BY e ->> 'kind' HAVING count(*) > 1) THEN
    RAISE SQLSTATE 'PT400' USING MESSAGE = 'two_primary_contacts',
      DETAIL = 'At most one contact of each kind is primary.';
  END IF;
  DELETE FROM registry.contact WHERE person_id = p_person_id;
  BEGIN
    INSERT INTO registry.contact (person_id, position, kind, value, relation, name, is_primary)
    SELECT p_person_id, e.ordinality, e.value ->> 'kind', btrim(e.value ->> 'value'),
           e.value ->> 'relation', NULLIF(btrim(e.value ->> 'name'), ''),
           COALESCE((e.value ->> 'primary')::boolean, false)
    FROM jsonb_array_elements(p_contacts) WITH ORDINALITY AS e(value, ordinality);
  EXCEPTION WHEN check_violation OR not_null_violation OR invalid_text_representation THEN
    RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_contact', DETAIL = SQLERRM;
  END;
END
$$;

CREATE FUNCTION api.find_person(personal_code text) RETURNS jsonb
LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  found uuid;
BEGIN
  SELECT p.id INTO found FROM registry.person p
  WHERE p.personal_code = registry.normalized_code(find_person.personal_code);
  IF found IS NULL THEN
    RAISE SQLSTATE 'PT404' USING MESSAGE = 'person_not_found';
  END IF;
  RETURN registry.person_json(found);
END
$$;

CREATE FUNCTION api.create_person(
    personal_code text, given_name text, family_name text, contacts jsonb, acting_user text)
RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  code  text := registry.normalized_code(create_person.personal_code);
  actor text := registry.require_acting_user(create_person.acting_user);
  new_id uuid;
BEGIN
  IF EXISTS (SELECT 1 FROM registry.person p WHERE p.personal_code = code) THEN
    RAISE SQLSTATE 'PT409' USING MESSAGE = 'person_exists';
  END IF;
  BEGIN
    INSERT INTO registry.person (personal_code, given_name, family_name)
    VALUES (code, btrim(create_person.given_name), btrim(create_person.family_name))
    RETURNING id INTO new_id;
  EXCEPTION
    WHEN unique_violation THEN
      RAISE SQLSTATE 'PT409' USING MESSAGE = 'person_exists';
    WHEN check_violation OR not_null_violation THEN
      RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_name', DETAIL = SQLERRM;
  END;
  PERFORM registry.replace_contacts(new_id, COALESCE(create_person.contacts, '[]'::jsonb));
  INSERT INTO registry.change_log (person_id, acting_user, action, before, after)
  VALUES (new_id, actor, 'create_person', NULL, registry.person_json(new_id));
  RETURN registry.person_json(new_id);
END
$$;

CREATE FUNCTION api.update_names(person_id uuid, given_name text, family_name text, acting_user text)
RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  actor text := registry.require_acting_user(update_names.acting_user);
  prior jsonb := registry.person_json(update_names.person_id);
BEGIN
  IF prior IS NULL THEN
    RAISE SQLSTATE 'PT404' USING MESSAGE = 'person_not_found';
  END IF;
  BEGIN
    UPDATE registry.person p
    SET given_name = btrim(update_names.given_name),
        family_name = btrim(update_names.family_name),
        updated_at = now()
    WHERE p.id = update_names.person_id;
  EXCEPTION WHEN check_violation OR not_null_violation THEN
    RAISE SQLSTATE 'PT400' USING MESSAGE = 'invalid_name', DETAIL = SQLERRM;
  END;
  INSERT INTO registry.change_log (person_id, acting_user, action, before, after)
  VALUES (update_names.person_id, actor, 'update_names', prior,
          registry.person_json(update_names.person_id));
  RETURN registry.person_json(update_names.person_id);
END
$$;

CREATE FUNCTION api.put_contacts(person_id uuid, contacts jsonb, acting_user text) RETURNS jsonb
LANGUAGE plpgsql SECURITY DEFINER SET search_path = '' AS $$
DECLARE
  actor text := registry.require_acting_user(put_contacts.acting_user);
  prior jsonb := registry.person_json(put_contacts.person_id);
BEGIN
  IF prior IS NULL THEN
    RAISE SQLSTATE 'PT404' USING MESSAGE = 'person_not_found';
  END IF;
  PERFORM registry.replace_contacts(put_contacts.person_id, put_contacts.contacts);
  UPDATE registry.person p SET updated_at = now() WHERE p.id = put_contacts.person_id;
  INSERT INTO registry.change_log (person_id, acting_user, action, before, after)
  VALUES (put_contacts.person_id, actor, 'put_contacts', prior,
          registry.person_json(put_contacts.person_id));
  RETURN registry.person_json(put_contacts.person_id);
END
$$;

COMMENT ON SCHEMA api IS
  'Person registry. Each call finds, creates or changes one person by personal code.';

COMMENT ON FUNCTION api.find_person(text) IS
$$Find a person by personal code
personal_code: 11 letters or digits; spaces around it are ignored and letters are upper-cased.
Returns id, personal_code, given_name, family_name and contacts (kind, value, relation, name, primary).
404 person_not_found when no person has the code; 400 invalid_personal_code for a malformed code.$$;

COMMENT ON FUNCTION api.create_person(text, text, text, jsonb, text) IS
$$Create a person with their contacts
personal_code: 11 letters or digits. given_name, family_name: 1 to 100 characters.
contacts: a list of {kind: mobile|phone|email, value, relation: self|relative|representative|other,
name (required unless relation is self), primary: at most one per kind}.
acting_user: the civil servant making the change, recorded in the change log.
Returns the person as find_person does. 409 person_exists when the code is taken;
400 invalid_personal_code, invalid_name, invalid_contacts, invalid_contact or two_primary_contacts.$$;

COMMENT ON FUNCTION api.update_names(uuid, text, text, text) IS
$$Correct a person's names
person_id: the id find_person returned. given_name, family_name: 1 to 100 characters.
acting_user: the civil servant making the change, recorded in the change log.
Returns the person as find_person does. 404 person_not_found; 400 invalid_name.$$;

COMMENT ON FUNCTION api.put_contacts(uuid, jsonb, text) IS
$$Replace a person's contacts
person_id: the id find_person returned. contacts: the whole new list, as for create_person;
contacts left out are removed. acting_user: the civil servant making the change, recorded in the
change log. Returns the person as find_person does. 404 person_not_found;
400 invalid_contacts, invalid_contact or two_primary_contacts.$$;

-- Functions are executable by PUBLIC by default; only persons_api may call the API, and nobody
-- but the owner may call the helpers.
REVOKE EXECUTE ON ALL FUNCTIONS IN SCHEMA api, registry FROM PUBLIC;
REVOKE ALL ON SCHEMA registry FROM PUBLIC;
GRANT USAGE ON SCHEMA api TO persons_api;
GRANT EXECUTE ON FUNCTION
    api.find_person(text),
    api.create_person(text, text, text, jsonb, text),
    api.update_names(uuid, text, text, text),
    api.put_contacts(uuid, jsonb, text)
  TO persons_api;

-- Demo data, like the seeded Keycloak users: the person matching the seeded applicant `bart`.
DO $$
BEGIN
  PERFORM api.create_person(
    '39001010001', 'Bart', 'Simpson',
    '[{"kind": "email", "value": "bart@example.com", "relation": "self", "primary": true},
      {"kind": "mobile", "value": "+372 5555 0001", "relation": "self", "primary": true}]'::jsonb,
    'seed');
END
$$;
