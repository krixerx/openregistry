-- Baseline of the backend's own tables, as Hibernate generated them from the
-- entities (Document, PaymentSession, CaseHistory, CaseHistoryStep, Notification) for both
-- PostgreSQL and H2. Flyway owns the schema; Hibernate only validates it
-- (spring.jpa.hibernate.ddl-auto=validate). There is one baseline and no
-- upgrade migrations: an entity change edits this file, and existing volumes
-- are recreated (docker compose down -v).

create table documents (
  id varchar(255) not null,
  process_instance_id varchar(255) not null,
  category varchar(255) not null,
  filename varchar(255) not null,
  content_type varchar(255) not null,
  s3_key varchar(1024) not null,
  uploader_user_id varchar(255),
  system_category varchar(255),
  created_at timestamp(6) with time zone not null,
  primary key (id),
  constraint uq_documents_system unique (process_instance_id, system_category)
);

create index idx_documents_pi on documents (process_instance_id);

create table payment_sessions (
  id varchar(255) not null,
  process_instance_id varchar(255) not null,
  process_definition_key varchar(255) not null,
  service_name varchar(255) not null,
  recipient varchar(255) not null,
  amount numeric(12,2) not null,
  currency varchar(3) not null,
  reference varchar(255) not null,
  status varchar(16) not null,
  created_at timestamp(6) with time zone not null,
  paid_at timestamp(6) with time zone,
  version bigint not null,
  primary key (id)
);

create index idx_payment_sessions_pi on payment_sessions (process_instance_id);

-- One record per top-level case, filled from the engine's case events
-- (casehistory). data is JSON held as text: H2 has no jsonb, and one column
-- type keeps this file valid on both databases. A deleted draft stays as a
-- row with status 'deleted' and no data, so late events cannot recreate it.
create table case_history (
  process_instance_id varchar(255) not null,
  case_number varchar(255),
  service_key varchar(255),
  process_definition_id varchar(255),
  started_by varchar(255),
  case_language varchar(255),
  assisted_by varchar(255),
  applicant_code varchar(255),
  applicant_name varchar(255),
  status varchar(16) not null,
  outcome varchar(255),
  started_at timestamp(6) with time zone,
  ended_at timestamp(6) with time zone,
  data text,
  last_seq bigint not null,
  updated_at timestamp(6) with time zone not null,
  primary key (process_instance_id)
);

create index idx_case_history_started_by on case_history (started_by, started_at desc);
create index idx_case_history_service on case_history (service_key, started_at);
create index idx_case_history_applicant_code on case_history (applicant_code);

-- A personal code's account, written only from a verified personal_code token claim. linked_at
-- stays null until the person's assisted cases have been moved to the account; linking_started_at
-- is the claim on that work, so two parallel requests never run it twice.
create table account_link (
  personal_code varchar(11) not null,
  username varchar(255) not null,
  created_at timestamp(6) with time zone not null,
  linking_started_at timestamp(6) with time zone,
  linked_at timestamp(6) with time zone,
  primary key (personal_code)
);

create table case_history_step (
  id varchar(36) not null,
  process_instance_id varchar(255) not null,
  position integer not null,
  step_id varchar(255) not null,
  kind varchar(16) not null,
  task_key varchar(255),
  name varchar(255),
  form_ref varchar(255),
  status varchar(16) not null,
  assignee varchar(255),
  candidate_group varchar(255),
  created_at timestamp(6) with time zone not null,
  assigned_at timestamp(6) with time zone,
  ended_at timestamp(6) with time zone,
  outcome varchar(255),
  completed_by varchar(255),
  primary key (id),
  constraint uq_case_history_step_step_id unique (step_id),
  constraint uq_case_history_step_position unique (process_instance_id, position),
  constraint fk_case_history_step_case foreign key (process_instance_id)
    references case_history (process_instance_id)
);

-- What the applicant of a case is told (Notifications). A row names the case, not the reader, who is
-- the case's started_by. The unique constraint makes a repeated event one notification. There is no
-- foreign key: a certificate may be filed before the case's record has arrived.
create table notifications (
  id varchar(36) not null,
  process_instance_id varchar(255) not null,
  kind varchar(32) not null,
  source_id varchar(255) not null,
  created_at timestamp(6) with time zone not null,
  read_at timestamp(6) with time zone,
  primary key (id),
  constraint uq_notifications_event unique (process_instance_id, kind, source_id)
);

create index idx_notifications_created_at on notifications (created_at);

-- Automatic reviewer assignment (ReviewerAssignment): per service whether new review tasks are
-- assigned by the rule, per reviewer whether they take work and how many open tasks at most, and
-- one record per decided task with its reason.
create table assignment_service (
  service_key varchar(255) not null,
  automatic boolean not null,
  changed_by varchar(255) not null,
  changed_at timestamp(6) with time zone not null,
  primary key (service_key)
);

create table assignment_reviewer (
  username varchar(255) not null,
  available boolean not null,
  max_open integer not null,
  changed_by varchar(255) not null,
  changed_at timestamp(6) with time zone not null,
  primary key (username)
);

create table assignment_record (
  step_id varchar(255) not null,
  process_instance_id varchar(255) not null,
  assignee varchar(255),
  reason varchar(2000) not null,
  decided_at timestamp(6) with time zone not null,
  primary key (step_id)
);
create index idx_assignment_record_decided_at on assignment_record (decided_at);
create index idx_assignment_record_assignee on assignment_record (assignee);
create index idx_case_history_step_group on case_history_step (candidate_group, status, ended_at);
create index idx_case_history_step_assignee on case_history_step (assignee, status);
