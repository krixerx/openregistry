create table "reg_test_books" (
  "code" varchar(10) not null,
  "title" varchar(20) not null,
  "last_number" integer not null,
  "weight" double precision,
  "active" boolean,
  primary key ("code")
);
insert into "reg_test_books" ("code", "title", "last_number") values ('BOOK-A', 'Book A', 0);
