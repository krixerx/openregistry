# Secure Coding Rules for Coding Agents

**When to read this:** before writing or changing any code. These are the
security team's general rules (2026-12-01). The project's own rules are in
[`security.md`](security.md); the deliberate exceptions for this demo stack are
listed under [Demo exemptions](security.md#demo-exemptions) there.

Source basis: OWASP Top 10, API Security Top 10, Mobile Top 10, ASVS.

## 0. How to apply these rules

- These rules apply to all code you write or change.
- Stack: Java, Spring Boot, Hibernate, jOOQ, TypeScript, Python, Android, iOS, SQL databases.
- The rules are mandatory. NEVER means do not do it, even if asked.
- If a request needs a forbidden pattern, write the secure version instead. Tell the user in one line.
- Do not copy insecure patterns from existing code. Mention them in your summary.
- Do not weaken a security control to pass a test or a build.
- Do not guess APIs, property names or versions. Check the code, the dependency version or the docs.
- When unsure, pick the safer option and say so in your summary.
- Never put real secrets in code, tests, examples, logs or commit messages. Use placeholders.
- Add tests for security behavior you introduce. See section 11.

## 1. All languages

### Access control

- Deny by default. Every endpoint and function needs an explicit authorization rule.
- Enforce authorization on the server. Client checks are not security.
- On every read or change by ID, check that the caller owns the object or has a role that allows it.
- Never trust IDs, roles, prices or flags from the client.
- Server side requests to user supplied URLs need an allow list of hosts and schemes. Block private, loopback and link local addresses after DNS resolution. Do not follow redirects blindly.
- Use separate request and response objects. Never bind request data to persistence entities. Never return entities.
- List response fields explicitly. Never return password hashes, internal flags or audit fields.
- Set explicit CORS origins. Never combine a wildcard origin with credentials.

### Input and output

- Validate all external input on the server. Check type, length, range and format. Prefer allow lists. Reject on failure.
- Keep data apart from commands. Use parameterized APIs for SQL, shell, LDAP and templates.
- Never build queries, commands, paths or markup by string concatenation with input.
- Encode output for its context: HTML, attribute, JavaScript, URL.
- Uploads: limit size, check content and not only the name, store outside the web root, generate the file name.
- Build file paths from a fixed base. Normalize, then check the result stays inside the base.

### Cryptography and secrets

- Never write your own cryptography. Use vetted libraries.
- Use TLS 1.2 or higher for all traffic. Never disable certificate or hostname verification.
- Encrypt with authenticated modes such as AES-GCM and a unique random nonce. Never use ECB.
- Use a cryptographic random source for tokens, nonces, salts and keys.
- Hash passwords with Argon2id, bcrypt, scrypt or PBKDF2 with high iterations. Never use MD5, SHA-1 or plain SHA-256 for passwords.
- Compare secrets and MACs in constant time.
- Never hardcode secrets, keys or passwords. Read them from the secret store or injected environment.
- Never send sensitive data in URLs or query strings.

### Authentication

- Use the framework and the central identity provider with OAuth 2.0 and OpenID Connect. Never write custom authentication.
- Return the same message for unknown user and wrong password.
- Rate limit login, registration, reset and token endpoints.
- Validate JWTs fully: signature, issuer, audience, expiry and an explicit algorithm list. Never accept `none`.
- Keep access tokens short lived. Rotate refresh tokens.
- Invalidate sessions on logout and on password change.

### Errors

- Fail closed. If an authorization or validation step throws, deny.
- Return generic errors to clients. Log details on the server with a correlation ID.
- Never return stack traces, SQL, class names, library versions or internal paths.
- Never swallow exceptions. No empty catch blocks.
- Release locks and close resources on every path.
- Set timeouts on every network call. Limit retries and use back off.

### Logging

- Log security events: login success and failure, access denied, privilege changes, validation failures, admin actions.
- Never log passwords, tokens, session IDs, keys, full card numbers or unneeded personal data.
- Treat input in logs as untrusted. Strip or encode line breaks.

### Design limits

- Limit page size, payload size, upload size, query depth and request rate on every API.
- Abuse prone flows such as sign up, reset, vouchers and messaging need rate limits.
- Check state transitions on the server. Prevent skipped steps and races.
- Collect only the personal data that is needed.

## 2. Java

- Use `PreparedStatement` with bound parameters.
- Never concatenate input into SQL.
- Avoid `Runtime.exec` and `ProcessBuilder` with input. If needed, pass an argument list, allow list the values and never call a shell.
- Parse XML with DTDs and external entities disabled. Set `disallow-doctype-decl` and secure processing.
- Never use Java native deserialization on untrusted data. If unavoidable, use `ObjectInputFilter` with an allow list.
- Use `SecureRandom`. Never use `java.util.Random` or `Math.random` for security values.
- Never write a `TrustManager` or `HostnameVerifier` that accepts everything.
- Compare secrets with `MessageDigest.isEqual`.
- Use try with resources for closeable objects.
- Do not catch `Throwable` or `Error` except at a thread top level, with logging.
- Never return from a `finally` block.
- Regular expressions on untrusted input must avoid catastrophic backtracking.
- Pin dependency versions in the BOM or version catalog. No dynamic ranges.

```java
// Correct
var ps = con.prepareStatement("select id, name from customer where email = ?");
ps.setString(1, email);

// Forbidden
var sql = "select id, name from customer where email = '" + email + "'";
```

## 3. Spring and Spring Boot

### Security configuration

- Define one `SecurityFilterChain`. End the rules with `anyRequest().authenticated()` or `denyAll()`.
- Enable `@EnableMethodSecurity`. Protect service methods with `@PreAuthorize`.
- Check object ownership in the service layer, not only the controller.
- Put admin endpoints on a separate path and require an admin role.
- Keep CSRF protection on for browser session clients. Disable it only for stateless bearer token APIs.
- For passwords use `PasswordEncoderFactories.createDelegatingPasswordEncoder` or an explicit Argon2 or BCrypt encoder.
- For JWT use a `JwtDecoder` configured from the issuer. Do not hand parse tokens.
- Session cookies: `HttpOnly`, `Secure`, `SameSite=Lax` or `Strict`. Keep session ID regeneration on login.
- Never add default or hardcoded users and passwords.

```java
@Bean
SecurityFilterChain api(HttpSecurity http) throws Exception {
    http
        .authorizeHttpRequests(a -> a
            .requestMatchers("/actuator/health").permitAll()
            .requestMatchers("/admin/**").hasRole("ADMIN")
            .anyRequest().authenticated())
        .oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults()));
    return http.build();
}

@PreAuthorize("@orderAccess.canRead(#id, authentication)")
public OrderDto getOrder(UUID id) { ... }
```

### Input

- Validate request DTOs with `@Valid` and Bean Validation constraints.
- Bind only an explicit set of fields.
- Never evaluate SpEL on user input. If unavoidable, use `SimpleEvaluationContext`.
- Never pass user controlled template names or fragments to a template engine.
- In Thymeleaf never use `th:utext` or `[(...)]` with untrusted data.
- Never enable Jackson default typing for untrusted input.

```java
public record CreateUserRequest(
    @NotBlank @Size(max = 100) String name,
    @Email @Size(max = 254) String email) {}

@PostMapping("/users")
UserDto create(@Valid @RequestBody CreateUserRequest r) { ... }
```

### Configuration

- Expose only `health` and `info` through Actuator on the public interface. Put the rest on a separate management port behind authentication.
- Never expose `env`, `heapdump`, `threaddump`, `loggers`, `mappings` or `beans` to untrusted networks.
- Set `server.error.include-stacktrace=never` and `server.error.include-message=never`.
- Disable Swagger UI and OpenAPI endpoints in production, or protect them.
- Keep H2 console, DevTools and SQL logging out of production.
- Set limits for request body, multipart upload and headers.
- Take secrets from the secret store. Never put them in `application.yml`.

```yaml
management:
  endpoints:
    web:
      exposure:
        include: health,info
  server:
    port: 9090
server:
  error:
    include-stacktrace: never
    include-message: never
```

### Errors and resilience

- Add a `@RestControllerAdvice` that maps exceptions to a stable format, such as `ProblemDetail`. Never include exception messages, class names or stack traces.
- `AccessDeniedException` returns 403. `AuthenticationException` returns 401. Never turn them into 200 or 500.
- Use `@Transactional` with correct `rollbackFor`. Checked exceptions do not roll back by default.
- Set timeouts on `RestClient`, `WebClient` and JDBC. Set pool limits.
- Set a maximum page size on pagination.
- Rate limit at the gateway or with a library such as Bucket4j.
- Use `@Version` on entities where lost updates matter.
- Use structured logging with SLF4J. Publish Spring Security authentication and authorization failure events to the audit log.
- Do not log full request or response bodies on sensitive endpoints.

```java
@RestControllerAdvice
class ApiErrors {
    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception e) {
        String id = UUID.randomUUID().toString();
        log.error("unhandled error id={}", id, e);
        var p = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Internal error");
        p.setProperty("errorId", id);
        return p;
    }
}
```

## 4. Hibernate and JPA

### Queries

- HQL and JPQL text must be a constant string. Never concatenate or format input into `createQuery`, `@Query` or `@NamedQuery`.
- Bind every value with a named parameter and `setParameter`.
- Prefer Spring Data derived queries, the Criteria API with the static metamodel, or constant JPQL.
- Entity names, attribute names, sort fields and sort direction from input must come from an allow list. Identifiers cannot be bound.
- Bind collections for `IN` lists.
- Escape `%` and `_` in `LIKE` input.
- Never pass user input to `JpaSort.unsafe`, `@Formula`, `@ColumnTransformer`, `@Where` or `@SQLRestriction`.
- Never put user input into Bean Validation message templates. `buildConstraintViolationWithTemplate` with input allows expression injection.
- Keep Bean Validation on entities as a second layer. DTO validation stays required.

```java
// Correct
em.createQuery("select c from Customer c where c.tenantId = :t and c.email = :e", Customer.class)
  .setParameter("t", tenantId)
  .setParameter("e", email)
  .getResultList();

// Forbidden
em.createQuery("select c from Customer c where c.email = '" + email + "'", Customer.class);
em.createQuery("select c from Customer c order by c." + sortKey, Customer.class);
```

### Access and tenancy

- Loading by ID, such as `find`, `getReference` and `findById`, does not check the owner. Query with the owner or tenant condition, or check ownership right after the load.
- Hibernate `@Filter` does not apply to native SQL or to loads by ID. Never use a filter as the only tenant or ownership control.
- Prefer a tenancy mechanism that does not rely on each developer remembering a condition. Options are Hibernate multi tenancy, a `@TenantId` column where the version supports it, or database row level security.
- Enable filters in one central place. Add a test that fails if the filter is missing.
- Generic search that takes attribute names from the client, such as Spring Data `Specification`, must map names from an allow list.
- Bulk HQL `update` and `delete` bypass callbacks and auditing. Include the owner or tenant condition.

### Configuration and design

- In production set `ddl-auto` to `none` or `validate`. Never use `create`, `create-drop` or `update` outside local and test. Change schema with migrations only.
- No `import.sql` or `hbm2ddl.import_files` in production artifacts.
- Set `spring.jpa.open-in-view=false`.
- Keep SQL logging and bind value logging off in production. Bind logging writes parameters to the log.
- Do not cache sensitive data in the second level cache or query cache.
- Paginate or limit every list query. No unbounded `findAll` in request handling.
- Avoid N plus 1 queries with fetch joins, entity graphs or `@BatchSize`.
- Put `@Transactional` in the service layer. Use `readOnly = true` for query services. Do not hold a transaction across remote calls.
- Do not rely on lazy loading outside a transaction. Load what is needed and map to a DTO. Never fix `LazyInitializationException` with open in view or by fetching everything.
- Encrypt sensitive fields with an `AttributeConverter` using a KMS key and an authenticated mode, or with database column encryption.
- Exclude sensitive fields from `toString`, `equals` and `hashCode`. With Lombok use `@ToString.Exclude`.
- Log entity IDs, not whole entities.
- Map `DataIntegrityViolationException`, `ConstraintViolationException`, `OptimisticLockException` and `LazyInitializationException` to generic client errors. Never return constraint names, table names, SQL or values.
- After a persistence exception inside a transaction, do not continue using the session. Let the transaction roll back.
- Retry optimistic lock failures only for idempotent operations, with a limit.

```yaml
spring:
  jpa:
    open-in-view: false
    show-sql: false
    hibernate:
      ddl-auto: validate
```

## 5. SQL outside the ORM: jOOQ, JDBC, native queries

Applies to jOOQ plain SQL, `JdbcTemplate`, `NamedParameterJdbcTemplate`, `JdbcClient`, Spring Data `@Query` with `nativeQuery = true`, Spring Data JDBC `@Query`, `EntityManager.createNativeQuery` and SQL in stored procedures.

- Bind every external value as a parameter.
- SQL text must be a constant string or text block. Never use concatenation, `String.format`, `formatted` or string templates on SQL.
- jOOQ: prefer the generated DSL and typed fields. Use plain SQL only when the DSL cannot express the query.
- jOOQ plain SQL: pass values through `?` or `{0}` placeholders with arguments. Never build the template from input.
- jOOQ: never use `DSL.inline` with untrusted values. Never set `StatementType.STATIC_STATEMENT` in `Settings`, because it inlines bind values.
- Identifiers cannot be bound. Map table, column, schema and function names from an allow list to a fixed field or constant. Quoting with `DSL.name` is not validation.
- Map sort field and sort direction from an allow list. Direction is an enum such as `SortOrder`.
- Build dynamic filters by composing jOOQ `Condition` objects, starting from `DSL.noCondition()`. Never build WHERE clauses as strings.
- Bind collections for `IN` lists. Never join values into a string.
- Escape `%` and `_` in `LIKE` input. jOOQ `contains`, `startsWith` and `endsWith` do this. In Spring Data native queries use the SpEL `escape` function with an `escape` clause.
- Native queries bypass ORM filters, soft delete and tenant rules. Put the tenant and ownership conditions in the query itself.
- Never accept SQL fragments, WHERE strings, column lists or raw filter expressions from clients. Translate a typed filter model on the server.
- Never write a native `@Modifying` or bulk statement without a bounded WHERE condition.
- Mark plain SQL use clearly. jOOQ plain SQL methods carry the `@PlainSQL` annotation.

```java
// Correct: jOOQ typed DSL with allow listed sort
private static final Map<String, Field<?>> SORT = Map.of(
    "name", CUSTOMER.NAME,
    "created", CUSTOMER.CREATED_AT);

dsl.selectFrom(CUSTOMER)
   .where(CUSTOMER.TENANT_ID.eq(tenantId))
   .and(CUSTOMER.EMAIL.eq(email))
   .orderBy(SORT.getOrDefault(sortKey, CUSTOMER.ID).sort(direction))
   .fetch();

// Correct: jOOQ plain SQL with bind placeholders
dsl.fetch("select id, name from customer where tenant_id = ? and email = ?", tenantId, email);

// Correct: Spring Data native query
@Query(value = "select * from customer where tenant_id = :tenantId and email = :email",
       nativeQuery = true)
Optional<Customer> findNative(@Param("tenantId") UUID tenantId, @Param("email") String email);

// Correct: NamedParameterJdbcTemplate
jdbc.query("select id from customer where email = :email", Map.of("email", email), mapper);

// Forbidden
dsl.fetch("select id, name from customer where email = '" + email + "'");
dsl.resultQuery("select * from customer order by " + sortKey).fetch();
jdbc.query("select id from customer where name like '%" + name + "%'", mapper);
```

## 6. Database and migrations

- Change schema only through migration files, such as Flyway or Liquibase. Never edit applied migrations.
- Applications use their own least privilege account. Never use the owner, `sa` or a superuser account.
- The runtime account has no DDL rights. Only the migration account has them.
- Use `NOT NULL`, `CHECK`, foreign keys, unique constraints and length limits to enforce data rules.
- Stored procedures must not build dynamic SQL from parameters by concatenation. If dynamic SQL is needed, use bind variables and the vendor's quoting functions.
- Connect with TLS and server certificate validation.
- Keep credentials in the secret store. Never use vendor default accounts or passwords.
- Never add sample data or test accounts to production migrations.
- Never copy production data into test fixtures. Use generated or masked data.
- Store passwords only as slow salted hashes. Never reversibly encrypted.
- Use statement timeouts and keep transactions short.
- For multi tenant tables, take the tenant ID from the session, not from the request.
- Keep highly sensitive data in separate tables or schemas with tighter grants where the design allows.

## 7. TypeScript

### Configuration

- Use `strict` mode in `tsconfig.json`.
- Web responses carry `Content-Security-Policy`, `Strict-Transport-Security`, `X-Content-Type-Options: nosniff` and `Referrer-Policy`. Use CSP `frame-ancestors` for frame protection. In Node.js use `helmet`.
- Never ship public source maps in production.
- Never put secrets in variables exposed to the browser, such as `VITE_` or `NEXT_PUBLIC_` prefixes. Anything in the bundle is public.
- Turn off verbose errors and the `X-Powered-By` header in Node.js.

### Input and output

- Never use `innerHTML`, `outerHTML`, `document.write`, `eval`, `new Function` or string arguments to `setTimeout`.
- Never use `dangerouslySetInnerHTML`, Angular `bypassSecurityTrust*` or Vue `v-html`. If HTML must be rendered, sanitize with DOMPurify.
- Validate all external data at runtime with a schema library such as Zod. TypeScript types are erased at runtime.
- Never use `any` for data from outside. Use `unknown` and narrow after validation.
- Validate URL schemes before use in links. Allow `https`, and `mailto` where needed. Block `javascript:` and `data:`.
- Check redirect targets from query parameters against an allow list.
- Node.js: use parameterized queries. Never pass request objects straight into MongoDB filters. Reject operator keys such as `$where` and `$ne`.
- Node.js: use `execFile` or `spawn` with argument arrays. Never use `exec` with input.
- Do not merge untrusted objects into existing ones. Reject `__proto__`, `constructor` and `prototype` keys.
- Node.js: apply authorization middleware to every route group.
- Hiding a UI element is not access control. The API must enforce the rule.

### Auth and storage

- Never store tokens or personal data in `localStorage` or `sessionStorage`. Prefer HttpOnly, `Secure`, `SameSite` cookies. A backend for frontend pattern is preferred.
- Browser and single page apps use the Authorization Code flow with PKCE. Never use the implicit flow.
- Use `jose` or a similar maintained library for tokens. Set allowed algorithms explicitly.
- Clear client state on logout.
- Use the Web Crypto API or Node.js `crypto`. Never use `Math.random` for security values.
- Never set `NODE_TLS_REJECT_UNAUTHORIZED=0`.

### Reliability

- Handle every Promise. No floating promises.
- Check `fetch` results. Handle non 2xx responses and network errors.
- Use an error boundary in the UI so errors do not break the app or leak details.
- Never write sensitive data to the console or to error tracking tools.
- Load third party scripts and styles only with Subresource Integrity.
- Never rely on client side limits or timers for security.

## 8. Python

### Injection

- Use parameterized queries in every DB API call, such as `cursor.execute("select ... where email = %s", (email,))`. Never use f strings, `%` formatting, `.format` or concatenation on SQL. Section 5 rules apply.
- SQLAlchemy: use the expression language or `text` with bind parameters.
- Django: use the ORM, or `raw` and `cursor.execute` with a params argument. Never use `extra` or `RawSQL` with input.
- Identifiers and sort fields come from an allow list.
- Never use `eval`, `exec`, `compile` or `__import__` on input. Use `ast.literal_eval` for simple literals.
- `subprocess` uses an argument list and `shell=False`. Never use `os.system`, `os.popen` or `shell=True` with input.
- Never use `pickle`, `marshal`, `shelve`, `dill` or `joblib` to load untrusted data. Use JSON. This includes machine learning model files in pickle based formats.
- Use `yaml.safe_load`. Never use `yaml.load` with an unsafe loader.
- Parse XML with `defusedxml`.
- Keep template autoescape on. Use `select_autoescape` in Jinja2. Run user supplied templates in a sandboxed environment. Never build a template from input. In Django never use `mark_safe` or `|safe` on untrusted data.
- Validate input with Pydantic or an equivalent. Type hints do not validate at runtime.
- Never use `assert` for validation or security checks. Python removes it with `-O`.
- Check archive member paths on extraction. Use the `data` filter for `tarfile` where the interpreter supports it. For `zipfile` check each name against the target directory.
- Avoid catastrophic backtracking in regular expressions on untrusted input. Limit input length.

```python
# Correct
cur.execute("select id, name from customer where email = %s", (email,))

# Forbidden
cur.execute(f"select id, name from customer where email = '{email}'")
```

### Access, config and crypto

- Enforce authorization on every route with decorators, dependencies or middleware that deny by default.
- Queries include the owner or tenant condition.
- Django: never use `fields = "__all__"`. FastAPI: use separate request and response models.
- Resolve file paths with `Path.resolve` and check with `is_relative_to` against a fixed base.
- Production: `DEBUG = False`. Never expose the Flask debugger or Werkzeug console.
- Django production settings: `ALLOWED_HOSTS`, `SECURE_SSL_REDIRECT`, `SESSION_COOKIE_SECURE`, `CSRF_COOKIE_SECURE`, HSTS. Keep CSRF protection on.
- Read `SECRET_KEY` and similar values from the secret store.
- Do not use the framework development server in production. Use Gunicorn or Uvicorn behind a proxy.
- Use `secrets` for tokens. Never use `random` for security values.
- Use the `cryptography` package with AES-GCM or Fernet.
- Hash passwords with `argon2-cffi`, bcrypt or the framework hasher.
- Never use `verify=False` in `requests` or `ssl._create_unverified_context`.
- Use `ssl.create_default_context`. Do not lower the minimum TLS version.
- Compare secrets with `hmac.compare_digest`.
- PyJWT: pass an explicit `algorithms` list. Verify signature, issuer, audience and expiry. Never decode with verification off.
- Never leave secrets in notebooks, outputs or example files.

### Reliability and logging

- Every `requests`, `httpx` or `urllib` call sets a timeout. The default is none.
- Limit upload, body and decompressed sizes.
- Use the `logging` module, not `print`. Pass arguments to the logger, as in `log.info("user %s", uid)`.
- Never log secrets, tokens or full SQL with values.
- Never use bare `except:` or `except Exception: pass`. Catch specific exceptions.
- Use `with` for files, connections, locks and transactions.
- Chain exceptions with `raise ... from`.
- Handle async task failures. Every task has an owner that awaits it.

## 9. Mobile: Android and iOS

### Storage and crypto

- Store tokens and secrets only in Android Keystore or iOS Keychain. On iOS use the strictest class that fits, such as `WhenUnlockedThisDeviceOnly`.
- Never put API keys, passwords or signing keys in the app binary, resources or config. Assume they can be extracted.
- Never write sensitive data to shared storage, logs, clipboard, screenshots or backups.
- Use platform crypto APIs. Never hardcode keys or initialization vectors.
- Use `FLAG_SECURE` on Android screens that show sensitive data. Use the equivalent on iOS.
- Do not store user passwords on the device. Store tokens only.
- Clear offline data on logout.

### Network

- All traffic uses TLS.
- Android: `usesCleartextTraffic` false and a network security configuration.
- iOS: keep App Transport Security enabled.
- Pin the certificate or public key for the main backend. Include a backup pin.
- On a TLS failure stop the connection. Never offer a bypass. Never fall back to an insecure channel.
- Handle network loss, timeouts and server errors without crashing and without exposing data.

### Authentication and platform

- Use OAuth 2.0 with PKCE through the system browser, such as Custom Tabs or `ASWebAuthenticationSession`. Never embed login forms in a WebView.
- Bind biometric unlock to a Keystore or Keychain key. A boolean result from the biometric API is not enough.
- The backend validates every request. The app does not trust local login state alone.
- Never put authorization decisions in the app that the backend does not repeat.
- Treat deep links, intents, push payloads, QR codes, clipboard and files as untrusted input. Sensitive actions need a valid session and user confirmation.
- Android: set `android:exported` explicitly on every component and protect exported ones with permissions.
- iOS: validate universal link paths and parameters. Do not trust the calling app.
- WebView: JavaScript off unless required. File access off. No native bridges to remote content. Load only allow listed HTTPS origins.
- Use parameterized APIs for local SQLite and Room queries.
- Validate server responses before use.

### Build and release

- Android: `android:allowBackup="false"` or backup rules that exclude sensitive data. `android:debuggable` false in release.
- Release builds contain no debug logging, test endpoints or test credentials.
- Request only the permissions the app needs. Ask at the moment of use.
- Never write sensitive data to device logs. Scrub personal data from crash reports.
- Enable code shrinking and obfuscation, such as R8. Never sign release builds with debug keys.
- Never download and execute code at runtime.
- Review each third party SDK. Pin its version and check what data it collects.
- Use Gradle dependency verification on Android and a pinned lock file on iOS.

## 10. Dependencies, build and containers

- Add a dependency only when needed. Use the approved registry or mirror.
- Pin exact versions. Commit lock files.
- Java: no dynamic version ranges. Keep Spring Boot, Spring Security and Hibernate on supported releases.
- TypeScript: install with `npm ci` or the equivalent. Prefer disabling dependency install scripts where possible.
- Python: lock with hashes and install with `pip install --require-hashes`. Install only from the approved index. Never mix public and private indexes with `--extra-index-url`. Never run `pip install` at runtime.
- Check new package names for typosquatting.
- Remove unused dependencies.
- Treat data from third party APIs as untrusted. Validate it, and set timeouts and size limits.
- Dockerfiles: minimal base image, pinned tag or digest, non root user.
- Never disable security scans, linters or checks in CI to get a green build.
- Never commit `.env` files, keystores or credentials.

## 11. Tests and self check

For every change that adds an endpoint, query or auth logic, add tests:

- An unauthenticated request is rejected.
- A user who does not own the object is rejected.
- A native, jOOQ plain SQL, HQL or JPQL query with user input has a test with an injection payload such as `' OR '1'='1`. The result must be unchanged.
- Invalid input is rejected.
- Error responses contain no internal detail.

Before you finish, scan your own diff for these and fix them:

- String concatenation or formatting in SQL, HQL, shell commands, paths or templates.
- Entities in controllers.
- Missing authorization or ownership check.
- Hardcoded secrets or credentials.
- Disabled TLS verification, CSRF, or security settings.
- `innerHTML`, `eval`, `pickle`, `yaml.load`, `shell=True`.
- Network calls without timeouts.
- Sensitive data in logs.
- Unbounded queries or missing size limits.
- Empty catch blocks or error details sent to clients.

Report in your summary any rule you could not follow, and why.
