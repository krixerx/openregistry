# Java rules

**When to read this:** before writing, changing or reviewing Java code or a Flyway migration in
`cib7/`, `backend/` or `document-service/`.

**Contents:** [How to apply](#how-to-apply) · [Java style](#java-style) ·
[REST API](#rest-api) · [Error handling](#error-handling) · [Data access](#data-access) ·
[Database schema](#database-schema) · [Tests](#tests) · [Rules not taken](#rules-not-taken)

These are the general Java rules. They were adapted from the ITS development rules in January 2027
and keep their IDs, so the numbers have gaps. What other files already hold is not repeated here:

| Subject | Where |
|---|---|
| Security: access, secrets, input, logs, cryptography, timeouts, XML, files | [`secure-coding.md`](secure-coding.md), [`security.md`](security.md) |
| Lessons of this project, B1-B21 | `.claude/skills/backend-conventions/SKILL.md` |
| Comments | `.claude/rules/code-comments.md` |
| Formatting and import order | Google Java Style, enforced by Spotless in `mvn verify` |

## How to apply

- A rule holds for new and changed code. Code that breaks one is brought in line when it is changed
  for another reason, or in a change of its own.
- Severities are those of `backend-conventions`: a **BLOCKER** stops a commit, a **WARNING** needs a
  stated reason to skip, **INFO** is advice.
- No tool checks these rules yet. The **Detect** column says what a reviewer looks for. A match is a
  reason to read the code, not yet a finding.
- A line that breaks a rule on purpose has a comment with the rule ID and the reason:
  `// DA-22: <reason>`. When a rule gets a second exception of the same kind, change the rule here.
- A new rule takes the next free number of its prefix. An ID is never renumbered or reused.
- Where these rules and `security.md` or `secure-coding.md` differ, the security documents win.

## Java style

| ID | Severity | Rule | Why | Detect |
|---|---|---|---|---|
| JV-1 | WARNING | Dependencies come in through the constructor into `private final` fields. `@Autowired` stands only on a constructor, and only when the class has more than one. | The class cannot exist without its dependencies, and a test can build it without Spring. | `@Autowired` or `@Value` on a field or a setter in `src/main` |
| JV-2 | WARNING | Imports name each class. No wildcard imports. | A reader sees where each name comes from. | `import ...*;` |
| JV-3 | INFO | Inline a constant, method or class with one caller when it only holds a value or forwards a call. Keep names with business meaning (`isExpired()`), named facts (a path, a header, a configuration key) and layer boundaries (a repository, a client). | Local detail is easiest to read where it is used. | A private method with one caller whose body is one forwarding call |
| JV-6 | WARNING | A variable that holds an object that does work is named after its type: `ProcessEngine processEngine`, `CaseHistoryRepository caseHistoryRepository`. This covers fields, parameters and local variables, with a class of this repository or of a library: services, repositories, clients, filters, `ObjectMapper`, `JdbcTemplate`, `MockMvc`. Two of one type in the same class get a role in front: `renderingRestClient`. Free are values (strings, numbers, times, collections, records, enums, entities), plain JDK types, nested types, static fields, record components and lambda parameters. | `cases.find(..)` does not show whether it reaches the database, the engine or plain logic, and the same short name means different types in different classes. | A variable of such a type whose name does not end with the type name: `engine`, `cases`, `json`, `lock` |

## REST API

| ID | Severity | Rule | Why | Detect |
|---|---|---|---|---|
| API-1 | WARNING | A controller holds no business logic: it reads the request, calls a service and maps the result to an answer. It never uses a repository or `JdbcTemplate`. Access checks through `CaseAccessService` may stay in the controller. | Logic in a controller is not reused by other entry points and can be tested only over HTTP. | A repository in a controller's constructor. A controller method that combines several engine or registry calls, or branches on business data |
| API-2 | WARNING | A service does not take or return a record that is nested in a controller. A record that both use belongs to the service's package. | The API and the service can then change apart. | An import of a `...Controller` type in a class that is not a controller |
| API-3 | BLOCKER P1 | An `@Entity` is never a request body, a response or a part of one. | A bound entity lets the caller set fields such as the status. A returned one shows every new column. | An `@Entity` as a controller's parameter, return type or response field |
| API-4 | WARNING | A request record has Bean Validation constraints for what they can say (required, length, range, format), and the controller takes it with `@Valid`. A hand-written check stays only for what a constraint cannot say. Form values are the exception: the generated schema checks them (`security.md` §2). A value checked against a fixed list needs no size. `backend/` has no validation starter yet; the first change that follows this rule there adds it and keeps the published error codes. | Invalid input is refused in one way, before it reaches a service. The limits are visible in the record and in the OpenAPI description. | A `@RequestBody` without `@Valid`. A `String` or a list in a request record without a size limit. `isBlank()` or `length()` on a request value followed by a 400 |
| API-5 | BLOCKER P1 | Personal data and secrets never go in a URL path or query string. Capability tokens are the exception, with the masking B18 describes. | URLs end up in access logs, proxies and browser history. | A personal code, a name or free search text as a `@PathVariable` or `@RequestParam` |
| API-6 | INFO | A fact has one name in every layer: `caseNumber` in the API and in Java, `case_number` in the database. | A search for the name then finds every layer. | `@JsonProperty` or `@Column(name = ..)` that gives another word |
| API-7 | WARNING | A new endpoint answers with an object, never a bare JSON array (`{"items": [..]}`). An existing array stays, because changing it breaks clients. | Paging and other fields can be added later without breaking clients. | A controller method that returns a `List`, or a `ResponseEntity` with one |
| API-8 | WARNING | A closed set of values is an enum in the request, not a `String` the code compares. Defaults stand in the signature (`defaultValue`) or in the request record's compact constructor, and types are final (`UUID`, `LocalDate`, `int`). | The signature shows the whole input, and a wrong value is refused without code. | `valueOf`, `parse..`, `Set.of(..).contains(..)` or `x == null ? DEFAULT : x` on a request value in a controller |

## Error handling

| ID | Severity | Rule | Why | Detect |
|---|---|---|---|---|
| EH-1 | WARNING | An exception becomes an HTTP answer in one place per module: the `@RestControllerAdvice` in its `errors` package, or an advice shared by the controllers of one area (`DocumentRefusals`). The same exception is not mapped in several controllers. A controller may word a refusal of its own that no exception carries (B18). A servlet filter writes its refusals itself, because an advice does not see it. | The same failure gets the same status, code and log line everywhere. | `try`/`catch` in a controller that ends in a `ResponseEntity`. The same `@ExceptionHandler` in two controllers |
| EH-2 | BLOCKER P1 | An error answer holds no stack trace, class name, SQL or constraint name, and no message of an exception we did not write. | Internal detail helps an attacker. | `getMessage()` of a framework or unexpected exception in an answer |
| EH-3 | BLOCKER P2 | A caught exception is handled, logged, or thrown again with its cause. A catch that turns a failure into an empty or default result logs it, unless the exception is the expected answer to the question (a 404 to "does it exist", malformed input that is refused). In an access check, a failure refuses. | A swallowed failure looks like "nothing found" (B12). | An empty `catch`. A `catch` that returns `null`, `false` or an empty value with no log line. `new ..Exception(msg)` without the cause |
| EH-4 | WARNING | No `catch` of `Throwable` or `Error` except at the top of a thread, with logging. `catch (Exception)` only where a library declares it or at the top of a job. No `return` or `throw` in `finally`. | A broad catch hides programming errors. | `catch (Throwable`, `catch (Error`, `catch (Exception` |
| EH-5 | WARNING | A caught `InterruptedException` sets the flag again with `Thread.currentThread().interrupt()`. | Otherwise the thread does not learn that it should stop. | `InterruptedException` in a `catch`, also through `catch (Exception` |

## Data access

`backend/` and `document-service/` use Spring Data JPA. `cib7/` has no JPA: its own tables are
written with `JdbcTemplate` or the engine's API.

### Queries

| ID | Severity | Rule | Why | Detect |
|---|---|---|---|---|
| DA-1 | WARNING | Entities are read and written through Spring Data repositories: inherited methods, derived queries or a constant `@Query`. `JdbcTemplate` or a native query is for what those cannot express, and for tables with no entity; the class that holds it is a `@Repository`. | The persistence model stays predictable, and special SQL is easy to find. | `JdbcTemplate` or `EntityManager` outside a `@Repository`. JDBC on a table that has an entity |
| DA-6 | INFO | A list or a check that needs few fields uses a projection, not the whole entity. A relation is `LAZY` and is loaded with `@EntityGraph` when the caller reads it. No query runs once per row of another. | Case records hold the whole case data as text, so loading many of them is expensive. | A query or remote call inside a loop over a query's result. `@ManyToOne` without `LAZY` |
| DA-7 | INFO | SQL or JPQL of more than one line is a text block. | It can be read and copied to a database client. | `" ..." + " ..."` in a query |
| DA-9 | WARNING | A lookup of one row returns `Optional`. A conditional update or delete returns its row count, and the caller uses it when zero rows means something. | The caller must decide what absence means, and B8 depends on the count. | A repository method that returns `null`. An ignored count of a conditional write |
| DA-10 | INFO | A query with more than three values binds them by name (`:name`). | With many `?`, the order is easy to get wrong. | A long argument list after a SQL text |
| DA-11 | INFO | A status or kind has one definition (an enum or a constant), and a query takes it as a parameter. | A search for the constant then finds the query. | `'deleted'`, `'user'` and the like inside a query text |
| DA-14 | BLOCKER P2 | A list query has a limit the caller cannot raise, a list read from the engine included, unless the list is small by its nature. | An unbounded query grows with the table. | `findAll()` or a `List` without `Pageable` on a growing table. A page size from the request with no upper limit |
| DA-15 | BLOCKER P1 | A sort field or direction from the request goes through an allow list. | Identifiers cannot be bound. | A request value in `Sort.by` |
| DA-16 | WARNING | Input in a `LIKE` pattern has `%`, `_` and the escape character escaped, or cannot hold them. | An unescaped `%` matches every row. | `like` with a value built from input |

### Transactions

| ID | Severity | Rule | Why | Detect |
|---|---|---|---|---|
| DA-12 | WARNING | A transaction holds only the statements that must commit together. When a method also does other work, the statements go in a `TransactionTemplate` block. A single repository call needs none of its own, a `@Modifying` query excepted. | With `@Transactional` on a long method, a line added later joins the transaction without anyone seeing it. | `@Transactional` on a method that does more than database work |
| DA-21 | BLOCKER P2 | `@Transactional` stands in a service, never in a controller, and not on a private or final method. A method that runs outside a transaction does not call an annotated method of its own class. | Spring opens the transaction in a proxy, so a call within the class runs without one and gives no error. | `@Transactional` in a `...Controller`. An unqualified call of an annotated method from one that has no transaction |
| DA-22 | BLOCKER P2 | No call leaves the service inside a transaction: no engine, registry, Patchbay, document service or storage call, no mail. An event published in a transaction is handled after the commit, and on another thread (`AfterCommitWorker`) when the listener calls another system or the database. Exceptions: work that must run under a case's lock goes through `CaseLock`, which limits how many connections such calls hold; in `cib7/`, connector calls and the case event delivery run in the engine's transaction, with timeouts and a pool larger than the number of job threads. | An open transaction holds one of a few database connections, and a listener after the commit still holds it. When the engine hangs, a few such requests stop the whole backend. What the other system did also stays done when the transaction rolls back. Before you move a call behind the commit, decide how it is repeated when it fails. | An `EngineClient`, `RegistryClient`, `...Client` or a passed-in `Runnable` used in a `@Transactional` method or a `TransactionTemplate` block. A `@TransactionalEventListener` that does its work on the same thread |
| DA-23 | WARNING | No second transaction while one is open: no `REQUIRES_NEW` or `NESTED`, no second connection from the same pool. Work that must commit alone has a small pool of its own (`CaseNumberCounter`). | One part commits while the outer part can still roll back. Requests that hold one connection and wait for a second block each other. | `propagation =`, `setPropagationBehavior`, `getConnection()` |
| DA-25 | BLOCKER P2 | No `@Async`, executor or parallel stream inside a transaction. | A transaction belongs to its thread. | These in a transactional method |
| DA-27 | WARNING | No pessimistic lock where a unique constraint, `@Version` or an `UPDATE` with the expected state and a row count can do the work (B8). The accepted cases are the case record (`CaseHistoryRepository.lockById`), because events, drafts and signatures of one case must run one after another, and claiming work with `FOR UPDATE SKIP LOCKED` (`CaseEventOutbox`). A new case is added here. | A lock makes other requests wait, and two locks can deadlock. | `@Lock`, `PESSIMISTIC_`, `for update` |

### Entities

| ID | Severity | Rule | Why | Detect |
|---|---|---|---|---|
| DA-13 | INFO | A `NOT NULL` column has `nullable = false` in its entity. | The entity shows the shape of the table. `ddl-auto: validate` does not compare it. | Compare the entity with the migration |
| DA-17 | BLOCKER P2 | An entity that two requests can change at once has `@Version`, or every change goes through a lock or a conditional update. | Otherwise the second save silently overwrites the first. | An entity with changing fields and none of the three |
| DA-18 | WARNING | A failed optimistic lock is retried only for an operation that is safe to repeat, with a limit. Otherwise it is a 409. | A blind retry repeats a change that was meant to happen once. | A retry loop around a write. An optimistic lock failure that ends as a 500 |
| DA-19 | BLOCKER P2 | After a persistence exception in a transaction, the session is not used again. In `cib7/`, a listener does not catch the exception of an engine service it called and go on. | Hibernate leaves the session in an undefined state, and Postgres refuses every later statement. A failed engine command marks the whole transaction for rollback, so the commit fails later. | A `catch` of a persistence or engine exception followed by more work in the same transaction |
| DA-20 | WARNING | An entity has no `toString`, or one with only its id. Personal data is not put in a second-level cache. | It would reach every log line that prints the entity. | `toString` in an `@Entity` |

## Database schema

For the migrations of the three Java modules. Applied ones stay as they are (DB-4). The registries have their own
(`person-registry/`, `domain-registry/`).

| ID | Severity | Rule | Why | Detect |
|---|---|---|---|---|
| DB-1 | WARNING | A migration is plain SQL in `V<n>__<what_it_does>.sql` that runs on both Postgres and H2. A Java migration only runs the engine's own scripts (B10). | The file shows exactly what the database runs. | A new Java migration |
| DB-2 | BLOCKER P2 | A migration inserts no sample or test data. | It would reach every deployment. | `insert` in a migration |
| DB-4 | BLOCKER P2 | A migration that reached `main` is never edited, not even a comment: Flyway's checksum covers it. A column is dropped or renamed, or gets `NOT NULL` without a default, only in a later release than the code that stops using it. | An edited file stops the service at startup. A deploy of an older commit is the rollback (`ci-cd.md`), and that code must still run on the new schema. | A changed `V*` file. A `drop` next to the code change that makes it possible |
| DB-5 | WARNING | A rule the database can hold is a constraint: `NOT NULL`, `CHECK`, a foreign key, a unique key, a length. A missing foreign key has its reason in the migration. | A constraint holds for every way of writing. | A status column without a `CHECK`. An id of another table without a foreign key |

## Tests

These add to B9, B13-B16 and B20.

| ID | Severity | Rule | Why | Detect |
|---|---|---|---|---|
| TS-1 | WARNING | (For a change, not for existing code.) A changed behaviour has a test of every field and branch it touches, not one example. | A forgotten field fails silently. | List the changed fields and branches and find a test for each |
| TS-2 | WARNING | A use case has at least one test that starts where it starts: the HTTP call, the engine event or the timer. | A test that starts at a repository does not prove the wiring. | An endpoint no test calls |
| TS-3 | WARNING | A list copied by hand (columns, fields, codes) has a test that compares it with its source. | A new entry is forgotten without an error. | Two lists of the same names with no test |
| TS-4 | INFO | No test only proves a constraint, a library or the framework. | It costs upkeep and proves nothing we wrote. | A test that touches no class of ours |
| TS-5 | WARNING | Production code has a production caller. Spring, JPA, a BPMN and a template count as callers. | Unused code has a cost and a risk. | A method used only in `src/test` |
| TS-6 | WARNING | The success test of an endpoint asserts the status, the body and what changed. | A status alone lets a wrong answer pass. | A success test that asserts only `200` |
| TS-8 | WARNING | An endpoint has a test for each refusal it can give: invalid input, not found, conflict. B14 says what to assert. | Nobody tries the error paths by hand. | A refusal in the code with no test |
| TS-10 | INFO | When the whole result is known, the test compares the whole result (`containsExactly`, `isEqualTo` on a record). | `contains` lets extra items pass. | `contains`, `isNotEmpty` where the result is known |
| TS-12 | WARNING | A test creates its own data and does not depend on what other tests leave. | Tests otherwise fail in another order. | `@TestMethodOrder`, shared ids |
| TS-13 | WARNING | SQL that behaves differently on Postgres and H2 (locks, `on conflict`, database-specific branches) also has a test on Postgres, as `PostgresTest` in `document-service/` does. Other tests stay on H2 (B16). | H2 accepts SQL that Postgres refuses, and the other way round. | A branch on the database product. `skip locked` |
| TS-14 | WARNING | Each module with endpoints has one test that reads all of them from the handler mappings and calls each without a token. The test lists the ones that are open on purpose. It counts as B13's "no token" case. `cib7/` has no endpoints of its own. | A new endpoint is covered without a new test. | No such test in the module |
| TS-15 | WARNING | A call to another system is answered at the wire (`HttpServer`, `MockRestServiceServer`) for each call that builds its own request. Elsewhere the client may be a mock. No `@Transactional` on a test. | A mocked client never builds the request, so a wrong path, header or body goes unseen. A test transaction hides the commit. | A `...Client` that only ever appears as `@MockitoBean` |

## Rules not taken

| Rule | Why it does not fit here |
|---|---|
| API-8, the ban on `@RequestParam` | Parameters in the signature with their `@Parameter` text are what the OpenAPI description is made from. |
| CM-1, CM-2 | `.claude/rules/code-comments.md` covers comments. |
| DA-1, the ban on JPQL | `secure-coding.md` §4 allows constant JPQL, and the repositories use it. |
| DA-2, DA-3 | There are no large batches, and nobody proposes a second query library. |
| DA-4 | In `secure-coding.md` §5. |
| DA-5, DA-8 | Spring Data derives the count queries, and no native query is mapped by hand. |
| DA-12, DA-21, a `...Transaction` class | `secure-coding.md` §4 puts `@Transactional` in the service layer. The dangers it guards against are in DA-21 and DA-22. |
| DA-26 | `secure-coding.md` §4 asks for read-only transactions in query services. |
| DA-28 | `@OptimisticLock` is not used. |
| DB-3, timestamps by trigger | The times come from the engine's events, not from the moment of the insert. |
| DB-6 | There are no stored procedures in these modules. `secure-coding.md` §6 has the rule. |
| JV-4 | In `secure-coding.md` §2. |
| JV-5 | This repository does not use Lombok. |
| SEC-1 to SEC-20 | In `secure-coding.md` and `security.md`. |
| TS-7, TS-9 | B13 and B14. |
| TS-11, `given`/`when`/`then` and the name pattern | Test names already say what is proven, and the markers go against the comment rules. |
| Requirement IDs in `@DisplayName` | The traceability gate they serve does not exist here. |
