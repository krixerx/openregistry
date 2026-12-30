-- When a record was copied to the document service. OldRecordsMove copies the rows without it.
alter table documents add column moved_at timestamp(6) with time zone;
