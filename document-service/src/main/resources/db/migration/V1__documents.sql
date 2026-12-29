create table documents (
  id varchar(255) not null,
  owner_type varchar(16) not null,
  owner_id varchar(255) not null,
  category varchar(63) not null,
  filename varchar(255) not null,
  content_type varchar(255) not null,
  s3_key varchar(1024) not null,
  uploader_user_id varchar(255),
  template varchar(63),
  created_by varchar(16) not null,
  requested_by varchar(255),
  request_key varchar(255) not null,
  created_at timestamp(6) with time zone not null,
  constraint pk_documents primary key (id),
  constraint uk_documents_request unique (owner_type, owner_id, request_key),
  constraint ck_documents_owner_type check (owner_type in ('CASE', 'PERSON', 'COMPANY')),
  constraint ck_documents_created_by check (created_by in ('ENGINE', 'BACKEND'))
);
