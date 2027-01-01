-- The document service holds the records. The check fails, and so keeps the table, when a row
-- was never copied there.
alter table documents add constraint ck_documents_copied check (moved_at is not null);
drop table documents;
