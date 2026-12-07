# exam-app-backend — Code Quality & Engineering Rules

These rules are tailored to `exam-app-backend`'s verified Java `11` + Spring Boot `2.7.14` + Spring Data JPA + MySQL `8.0` stack.

## 1. Naming & Structural Conventions
- **Layer Suffixes**: `*Controller`, `*Service`, `*Repository`, `*Request`/`*Response` (in `payload/`), `*Exception` (in `exception/`).
- **Layering Discipline**: Follow `controller -> service -> repository -> entity`. Do not inject `*Repository` directly into controllers (avoid repeating `CatalogController`'s legacy pattern).
- **Constants & Permissions**: Define RBAC strings as `resource:action` in `PermissionConstants` and shared values in `AppConstants`.
- **SQL Naming**: Use lowercase `snake_case` for MySQL tables, columns, indexes, and foreign keys in JPA `@Table`/`@Column` and `dbChangeLog.sql`.

## 2. Class & Method Responsibility
- Keep controllers thin: validate input (`@Valid` with `javax.validation`), delegate to a service, and return `ApiResponse.success(...)`.
- Keep business rules, Maker-Checker validation, ownership checks, and DTO assembly inside `@Service` classes.
- Avoid introducing unused entities, enums, or dead code.
- Keep Java 11 and Spring Boot 2.7.x (`javax.*`) compatibility; never introduce Java 17+ syntax or `jakarta.*` imports.

## 3. Complexity Management
- Extract cohesive private helpers for multi-step workflows (validation, entity-to-DTO mapping, scoring, Excel row parsing).
- Enforce state transitions explicitly using enums (`ExamStatus`, `ReleaseStatus`, `ApprovalDecision`) rather than scattered string comparisons.

## 4. Null, Optional & Exception Handling
- Use `Optional` from repositories (`findById(...).orElseThrow(() -> new ResourceNotFoundException(...))`).
- Throw specific domain exceptions (`ResourceNotFoundException`, `MakerCheckerViolationException`, `ExamIntegrityCompromisedException`, `IllegalArgumentException`, `IllegalStateException`) handled by `GlobalExceptionHandler`, rather than generic `RuntimeException` or swallowed catches.
- Validate request DTOs with `javax.validation.constraints.*` (`@NotNull`, `@NotBlank`, `@Size`, `@Min`, etc.).

## 5. Logging & Audit Safety
- Use SLF4J (`@Slf4j` or `LoggerFactory.getLogger(...)`) with parameterized placeholders (`log.warn("...", arg)`).
- Never log passwords, raw JWTs, refresh tokens, `EXAM_ENCRYPTION_KEY`, `INTEGRITY_SECRET_KEY`, `GEMINI_API_KEY`, or decrypted question/answer content.
- Route security-relevant denials and events through `AuditLogService`, preserving token/secret/`ENC:` redaction.

## 6. Resource & File Management
- Wrap file streams and Apache POI `Workbook` instances in `try`-with-resources (`QuestionExcelImportService`).
- Validate uploaded files by permission, extension, MIME type, magic bytes, bounded size, and path-traversal-safe UUID filenames (`FileController`).

## 7. Security Rules
- Annotate every new protected controller endpoint with `@RequirePermission` or `@RequireAnyPermission` unless intentionally public in `SecurityConfig`.
- Enforce service-level ownership / anti-IDOR checks whenever accessing or mutating exams, releases, results, or proctoring events.
- Preserve Maker-Checker Separation of Duties (`approver_id <> creator_id`), HMAC-SHA256 integrity signing/verification, AES-256-GCM field encryption, and `ProdSecurityEnvironmentValidator` checks.
- Use parameterized JPQL/Spring Data queries; never concatenate user input into native SQL strings.

## 8. Database, SQL & Performance Best Practices
- **Schema Sync (Mandatory)**: Any JPA entity/column/constraint/index change MUST be accompanied by matching DDL in `dbChangeLog.sql` and documentation in `DB_CHANGELOG.md`, because production runs `spring.jpa.hibernate.ddl-auto=validate`.
- **Avoid N+1 Queries**: Use `JOIN FETCH`, `@EntityGraph`, or batch repository queries when loading exams with versions, questions, answers, or releases.
- **Transaction Boundaries**: Mark query-only service methods `@Transactional(readOnly = true)`; keep transactions short and never hold DB transactions open across external HTTP calls (such as `GeminiService`). Preserve `noRollbackFor` where audit/lockout state must commit on auth failure.
- **Concurrency & Optimistic Locking**: Preserve `@Version` on `Exam`, `ExamVersion`, and `ExamRelease`, and handle concurrent updates cleanly. Be mindful of unbounded growth in in-memory `ConcurrentHashMap` caches (`TokenRevocationService`, `RateLimiterFilter`).
- **Indexing**: Add explicit indexes in `dbChangeLog.sql` for high-frequency filter/join columns (`exam_id`, `student_id`, `status`, `created_at`, etc.).

## 9. Testing Standards
- **Framework**: JUnit 5 + `@SpringBootTest` / `@WebMvcTest` + `MockMvc` + `spring-security-test` against H2 (`src/test/resources/application.yaml`).
- **Security Test Coverage**: For every new or modified endpoint, test authenticated success, unauthenticated `401`, unauthorized role/IDOR `403`, and workflow/integrity `409` conflicts where applicable.
- Keep `ProdFailFastSecurityTest` and all existing security integration tests passing.

## 10. Static Analysis & Verification
- **Configured Tools**: **No Checkstyle, SpotBugs, PMD, JaCoCo, or SonarQube plugin is configured in `pom.xml` or `Jenkinsfile`.** Do not invent unconfigured quality gates.
- **Actual Checks Available**:
  - `.\mvnw.cmd test` (full unit & integration suite against H2)
  - `.\mvnw.cmd test-compile` (Java 11 compilation check)
  - `./mvnw -B clean verify` (CI verification command from `Jenkinsfile`)
- Fix all new compiler warnings and verify `project_rules.md` compliance before completing a task.
