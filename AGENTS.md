# exam-app-backend — Google Antigravity Workspace Instructions

## 1. Project Overview
`exam-app-backend` (`com.android.app:exam-app-backend`) is the Java/Spring Boot REST and WebSocket/STOMP backend for the Internal Exam system. It implements 4-layer Hybrid Access Control (23 RBAC permissions across `ADMIN`, `TEACHER`, `APPROVER`, `STUDENT`), Maker-Checker exam approval, HMAC-SHA256 exam integrity verification, AES-256-GCM field-level encryption, live proctoring, Apache POI Excel import, and Gemini AI explanations.

## 2. Actual Technology Stack
- **Language & Runtime**: Java `11`, Spring Boot `2.7.14` (`javax.*` namespace), Maven Wrapper (`./mvnw`, Maven `3.9.15`).
- **Frameworks & Libraries**: `spring-boot-starter-websocket` (Spring Web/MVC + STOMP/SockJS), `spring-boot-starter-data-jpa` (Hibernate), `spring-boot-starter-security`, `spring-boot-starter-validation`, JJWT `0.11.5` (HS256), Lombok `1.18.36`, Apache POI `5.2.5`, Springdoc OpenAPI `1.7.0`, Google GenAI SDK `1.67.0` (pinned `< 2.0.0` for Java 11).
- **Databases & Schema**: MySQL `8.0` (`mysql-connector-j`), H2 in-memory (tests). Manual SQL schema & changelogs (`database_schema.sql`, `dbChangeLog.sql`, `DB_CHANGELOG.md`); prod runs `ddl-auto: validate`.
- **Testing**: JUnit 5, Spring Boot Test, MockMvc, Mockito, Spring Security Test, H2 (15 test classes, 62 tests).
- **CI/CD & Containers**: `Dockerfile` (`eclipse-temurin:11-jre`, non-root user), `docker-compose.yml`, `Jenkinsfile` (`./mvnw -B clean verify` -> Docker build/push -> SSH deploy).
- **Not Used**: Flyway/Liquibase, Redis/Spring Cache, MapStruct, Spring Boot Actuator, Checkstyle, SpotBugs, PMD, JaCoCo, or SonarQube.

## 3. Architecture Overview
- **Layering & DI**: Standard `controller -> service -> repository -> entity` with constructor injection (note: `CatalogController` currently injects repositories directly—do not replicate that pattern in new code).
- **API & Error Contracts**: Uniform `ApiResponse<T>` wrapper (`common/dto/ApiResponse.java`) and centralized `@RestControllerAdvice` (`advice/GlobalExceptionHandler.java`).
- **Security**: Stateless JWT + Refresh Token Rotation (`JwtTokenProvider`, `RefreshTokenService`), rate limiting (`RateLimiterFilter`), brute-force account lockout (`AuthService`), and AOP RBAC enforcement (`@RequirePermission` / `@RequireAnyPermission` -> `PermissionAspect` -> `PermissionEvaluatorService`).

## 4. Mandatory Coding Conventions
- **Inspect first**: Read existing controllers, services, repositories, entities, and applicable standards before changing code.
- **Java 11 & Spring Boot 2.7 Compatibility**: Use `javax.*` (`javax.persistence`, `javax.validation`, `javax.servlet`), never `jakarta.*`, and keep dependencies compatible with Java 11.
- **Layering & Mapping**: Put business logic, authorization/ownership checks, and transactions in `service/`; perform DTO mapping via service helpers (no MapStruct). Wrap controller outputs in `ApiResponse<T>` and validate inputs with `javax.validation`.
- **Constants & Secrets**: Centralize constants in `AppConstants` and `PermissionConstants`. Never hardcode secrets, keys, or role/permission literals.
- **Scope & Dependencies**: Avoid unrelated edits, unnecessary abstractions, or unapproved dependencies.

## 5. Business Logic & Security Preservation Rules
- **4-Layer Hybrid Access Control**: Always preserve RBAC (`@RequirePermission` / `@RequireAnyPermission`), service-level ownership/anti-IDOR checks, Maker-Checker Separation of Duties (`approver_id <> creator_id`), and DB PoLP (`docker/mysql/01-init-users.sh`).
- **Exam Integrity & Encryption**: Preserve `ExamVersion` immutability once status leaves `DRAFT`, HMAC-SHA256 verification (`ExamIntegrityService`), and AES-256-GCM field encryption (`AesGcmAttributeConverter`).
- **Auth & Audit Safety**: Preserve `noRollbackFor` on `AuthService.login` / `RefreshTokenService.rotateRefreshToken` (so lockouts/revocations persist), `AuditLogService` secret/token/ciphertext redaction, and `ProdSecurityEnvironmentValidator` fail-fast startup checks.
- **API Stability**: Do not modify public REST or STOMP (`/ws-proctoring`) contracts without authorization and coordination with `ExamApplication`.

## 6. Development Workflow
- Activate `.agents/skills/project-development/SKILL.md` (or invoke `/project-development`) for feature work, bug fixes, refactoring, SQL/JPA optimization, API integration, reviews, and testing.
- **Schema Synchronization**: Every entity/column/index/constraint change MUST update both `dbChangeLog.sql` and `DB_CHANGELOG.md` because production runs `ddl-auto: validate`.
- **Feature Tracking**: Update `FEATURE_CHANGELOG.md` for every feature, refactor, or business-logic change.

## 7. Build & Test Commands
- **Run full test suite (Windows)**: `.\mvnw.cmd test`
- **Compile check**: `.\mvnw.cmd test-compile`
- **Run a single test class**: `.\mvnw.cmd test -Dtest=ClassName`
- **CI full verification (Linux/Jenkins)**: `./mvnw -B clean verify`

## 8. Documentation-Reading Requirements
Before modifying code, consult `.agents/skills/project-development/SKILL.md` to determine which references apply, and read as needed:
- `.agents/skills/project-development/references/architecture.md`
- `.agents/skills/project-development/references/code-quality-rules.md`
- `project_rules.md`
- `docs/TONG_QUAN_HE_THONG_VA_LUONG_HOAT_DONG.md`
- `PLAN_TRIEN_KHAI_DE_THI_AN_TOAN.md`
- `DB_CHANGELOG.md` & `dbChangeLog.sql`
- `FEATURE_CHANGELOG.md`

## 9. Verification & Review Requirements
- Run `.\mvnw.cmd test` (or targeted tests followed by full `.\mvnw.cmd test`) after code changes.
- Never report tests as passing without executing them; report actual test counts and results.
- Verify permission annotations, `@Transactional` boundaries, schema changelog updates, and OpenAPI/client compatibility before completing work.
