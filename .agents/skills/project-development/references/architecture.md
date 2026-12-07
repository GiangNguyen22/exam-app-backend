# exam-app-backend — Verified Architecture Reference

All details below are verified directly from `d:\exam-app-backend`.

## 1. Technology Stack & Infrastructure
- **Language & Build**: Java `11`, Spring Boot `2.7.14` (`spring-boot-starter-parent`), Maven Wrapper (`./mvnw`, `wrapperVersion=3.3.4`, Apache Maven `3.9.15`), artifact `com.android.app:exam-app-backend:0.0.1-SNAPSHOT`.
- **Core Libraries (`pom.xml`)**:
  - Web & Realtime: `spring-boot-starter-websocket` (Spring Web/MVC + STOMP + SockJS).
  - Persistence: `spring-boot-starter-data-jpa` (Hibernate), `mysql-connector-j` (runtime), `h2` (test).
  - Security & Auth: `spring-boot-starter-security`, JJWT (`jjwt-api`, `jjwt-impl`, `jjwt-jackson` `0.11.5`, HS256).
  - Validation & Utilities: `spring-boot-starter-validation` (`javax.validation`), Lombok `1.18.36` (excluded from boot JAR), Apache POI `poi-ooxml:5.2.5`, Springdoc OpenAPI `springdoc-openapi-ui:1.7.0` (`/swagger-ui/index.html`, `/v3/api-docs`), Google GenAI SDK `com.google.genai:google-genai:1.67.0` (pinned `< 2.0.0` for Java 11).
- **Not Present**: Flyway/Liquibase, Redis/Spring Cache, Spring Mail, MapStruct, Actuator, Checkstyle/SpotBugs/PMD/JaCoCo/SonarQube.
- **Database & Profiles**:
  - MySQL `8.0` (`utf8mb4_unicode_ci`, `Asia/Ho_Chi_Minh`).
  - `application.yaml` (dev): `ddl-auto: update`.
  - `application-prod.yaml` (prod): `ddl-auto: validate`, `show-sql: false`.
  - `src/test/resources/application.yaml` (test): H2 in-memory (`jdbc:h2:mem:testdb;DB_CLOSE_DELAY=-1`), `ddl-auto: create-drop`.
  - `docker/mysql/01-init-users.sh`: DB PoLP separating `exam_app` (no `DROP`), `exam_report` (`SELECT` only), and `exam_deploy` (`ALL PRIVILEGES`).
- **CI/CD & Deployment**:
  - `Dockerfile`: Non-root user `app` (UID/GID `10001`) on `eclipse-temurin:11-jre`, `-XX:MaxRAMPercentage=75.0`.
  - `docker-compose.yml`: `mysql` 8.0 + `backend` service with fail-fast `${VAR:?...}` env vars.
  - `Jenkinsfile`: 5 stages (`Checkout` -> `Build and Test` via `./mvnw -B clean verify` -> `Build Docker Image` -> `Push Docker Image` -> `Deploy to Production` over SSH).

## 2. Package Layout & Module Responsibilities
```text
src/main/java/com/android/app/exam_app_backend/
├── ExamAppBackendApplication.java   # @SpringBootApplication, @EnableJpaAuditing, @EnableScheduling, TZ Asia/Ho_Chi_Minh
├── advice/
│   └── GlobalExceptionHandler.java  # @RestControllerAdvice mapping domain/security/validation exceptions
├── common/
│   ├── constants/AppConstants.java
│   └── dto/ApiResponse.java         # Standard {success, code, message, data} wrapper
├── config/                          # AuditingConfig, DataInitializer, GeminiClientConfig, WebConfig, WebSocketConfig
├── controller/                      # 14 REST controllers (Auth, Exam, ExamApproval, ExamRelease, Question, Result, ProctoringEvent, User, Rbac, StudentGroup, Catalog, File, AuditLog, Ai)
├── entity/                          # BaseEntity + 21 JPA entities + entity/enums/ (10 enums)
├── exception/                       # ExamIntegrityCompromisedException, MakerCheckerViolationException, ResourceNotFoundException
├── payload/                         # 51 Request/Response DTOs
├── repository/                      # 20 Spring Data JPA repositories
├── security/                        # SecurityConfig, JwtAuthenticationFilter, JwtTokenProvider, RateLimiterFilter, TokenRevocationService, CustomUserDetailsService, PermissionConstants (23), PermissionEvaluatorService, ProdSecurityEnvironmentValidator, RestAuthenticationEntryPoint, RestAccessDeniedHandler, annotation/, aspect/PermissionAspect, crypto/ (AesGcmAttributeConverter, CryptoKeyProvider)
└── service/                         # 14 services + service/imports/QuestionExcelImportService
```

## 3. Core Architectural Patterns
- **DI & Layering**: Constructor injection across `Controller -> Service -> Repository -> Entity` (exception: `CatalogController` injects repositories directly). Mapping is performed by manual helper methods.
- **Transactions**: `@Transactional` and `@Transactional(readOnly = true)` in services; `AuthService.login` (`noRollbackFor = {AuthenticationException.class}`) and `RefreshTokenService.rotateRefreshToken` (`noRollbackFor = {BadCredentialsException.class}`) persist failed-attempt lockouts/revocations; `AuditLogService.logSecurityAlert` uses `Propagation.REQUIRES_NEW`.
- **Optimistic Locking & Auditing**: `@Version Long entityVersion` on `Exam`, `ExamVersion`, `ExamRelease`. `BaseEntity` tracks `@CreatedDate` / `@LastModifiedDate`. `ExamApproval` is `@Immutable` with `@PreUpdate`/`@PreRemove` guards and DB `@Check(constraints = "approver_id <> creator_id")`.
- **Exception Handling & Logging**: `GlobalExceptionHandler` maps auth errors -> `401`, `ResourceNotFoundException` -> `404`, validation/`IllegalArgumentException` -> `400`, `AccessDeniedException`/`MakerCheckerViolationException` -> `403`, `ExamIntegrityCompromisedException`/`IllegalStateException` -> `409`. Logging uses SLF4J (`@Slf4j` / `LoggerFactory`), and `AuditLogService` redacts `Bearer`, secret key-value patterns, and `ENC:` payloads.

## 4. Security Architecture & Key Workflows
- **Authentication & Abuse Protection**:
  - `POST /api/auth/login` passes through `RateLimiterFilter` (in-memory IP sliding window on `/login` and `/refresh`, default 20 req/min) -> `AuthService` (5 failed attempts -> 15 min lockout, BCrypt, HS256 JWT [15m prod / 60m dev], SHA-256 hashed 7-day `RefreshToken`).
  - `POST /api/auth/refresh` performs single-use Refresh Token Rotation with reuse detection (revoking all user tokens on reuse). `POST /api/auth/logout` revokes the refresh token and blacklists the JWT in `TokenRevocationService`.
- **4-Layer Hybrid Access Control**:
  1. RBAC (`23` `resource:action` permissions across `ADMIN`, `TEACHER`, `APPROVER`, `STUDENT`) enforced via AOP `@RequirePermission` / `@RequireAnyPermission` (`PermissionAspect` -> `PermissionEvaluatorService`, logging `AuditResult.deny` to `audit_logs`).
  2. Ownership / Anti-IDOR checks in `ExamService`, `ExamReleaseService`, `ProctoringEventService` (`exam.createdBy == actor` unless `ADMIN`).
  3. Maker-Checker SoD in `ExamApprovalService` + DB check constraint.
  4. MySQL PoLP users.
- **Cryptography & Integrity**:
  - `AesGcmAttributeConverter` + `CryptoKeyProvider` transparently encrypt `Question.content`, `Answer.content`, and `Answer.explanation` (`ENC:<Base64(12B IV + ciphertext + 128b tag)>`, with plaintext fallback). Distinct `EXAM_ENCRYPTION_KEY` and `INTEGRITY_SECRET_KEY` are enforced.
  - `ExamIntegrityService` signs canonical sorted exam JSON with HMAC-SHA256 stored in `exam_versions.integrity_tag`, verified during approval, release, and student fetch/submit.
  - `ProdSecurityEnvironmentValidator` fails fast on startup in `prod`/`production` if secrets are missing/placeholder or `SEED_TEST_USERS=true`.
- **Exam Lifecycle, Proctoring & AI**:
  - Question bank CRUD (`/api/questions`), Apache POI import (`POST /api/questions/import`), and authenticated image upload/serving (`POST /api/files/upload` with magic-byte JPEG/PNG checks, UUID filenames, `X-Content-Type-Options: nosniff`).
  - Exam versioning (`DRAFT` -> `SUBMITTED` -> `IN_REVIEW` -> `APPROVED`/`REJECTED`/`CHANGES_REQUESTED` spawning `version_no + 1` in `DRAFT`).
  - `ExamReleaseService` schedules/releases exams to `StudentGroup`s (`@Scheduled` 30s sync & auto-submit) with emergency revocation.
  - `ProctoringEventController` (`/api/exams/{examId}/proctoring-events`) computes cheat risk score (`0-100`) and broadcasts over STOMP `/ws-proctoring` (`/topic/exam/{examId}/monitor`, `/queue/student/{studentId}/alerts`) with JWT auth on `CONNECT` and access checks on `SUBSCRIBE`.
  - `AiController` (`POST /api/ai/explain`) calls `GeminiService` (default `gemini-3.5-flash-lite`; returns `503` when `GEMINI_API_KEY` is unset).

## 5. Undocumented / Uncertain Areas & Verified Discrepancies
These verified observations should be confirmed with the maintainer before modifying related code:
1. **Endpoints Missing `@RequirePermission` Guards**: `CatalogController` (`POST /api/subjects`, `POST /api/subjects/{subjectId}/topics`), `StudentGroupController` (`POST/PUT/DELETE /api/groups/**`, `POST/DELETE /api/groups/{id}/members`), and `AiController` (`POST /api/ai/explain`) lack permission annotations—any authenticated user can invoke them. `CatalogController` also injects repositories directly.
2. **Double Path Segment in `ResultController`**: `@GetMapping("/results/exams/student/{studentId}")` under `@RequestMapping("/api/results")` maps to `/api/results/results/exams/student/{studentId}`.
3. **Unused Domain Artifacts**: `ActivityLog.java` and `ActivityEventType.java` have no active repository or service callers.
4. **JPA `@Id` Shadowing & Hardcoded Auditor**: `User`, `Exam`, and `Question` redeclare `@Id private Long id;` despite extending `BaseEntity`; `AuditingConfig.auditorProvider()` returns `"system"`, and `BaseEntity` lacks `@CreatedBy`/`@LastModifiedBy`.
5. **Single-Instance In-Memory Security State**: `RateLimiterFilter`, `TokenRevocationService` (`cleanupExpiredTokens()` is not `@Scheduled`), and `ProctoringEventService.recentAlertsByExamStudent` use local `ConcurrentHashMap`s—not shared across horizontal replicas and lost on restart.
6. **Permissive CORS & WebSocket Handshake Auth**: `WebConfig` (`allowedOrigins("*")`) and `WebSocketConfig` (`allowedOriginPatterns("*")`) are wildcard-open; `SecurityConfig` does not exempt `/ws-proctoring/**` HTTP handshake/SockJS endpoints (requiring HTTP Bearer auth in addition to STOMP `CONNECT` JWT).
7. **Doc & Implementation Discrepancies**:
   - `DB_CHANGELOG.md` mentions `failed_attempts`, whereas `dbChangeLog.sql` and `User.java` use `failed_login_attempts`.
   - `Jenkinsfile` invokes `docker compose -f compose.yaml`, while the repo file is `docker-compose.yml` (`compose.yaml` lives on the deploy host).
   - `AesGcmAttributeConverter` does not bind `exam_version_id` as GCM AAD (contrary to `PLAN_TRIEN_KHAI_DE_THI_AN_TOAN.md`) and falls back to plaintext if `CryptoKeyProvider` is unavailable.
   - `GlobalExceptionHandler` lacks a catch-all `Exception.class` handler for unexpected `500` errors.
8. **No Automated DB Migration Tool or Static Analysis**: Schema evolution relies on manual `dbChangeLog.sql` + prod `ddl-auto: validate`; no Flyway/Liquibase, Checkstyle, SpotBugs, PMD, JaCoCo, or SonarQube is configured.
