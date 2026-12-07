---
name: project-development
description: >-
  End-to-end development workflow and engineering standards for the exam-app-backend
  Java 11 / Spring Boot 2.7.14 / MySQL 8.0 repository. Activate when developing new
  features, fixing bugs, refactoring controllers/services/repositories, optimizing
  database schemas or JPA/SQL queries, tuning performance, integrating REST/WebSocket/AI
  APIs, conducting code reviews, checking static analysis/code quality, or writing and
  debugging Spring Boot tests.
---

# exam-app-backend Project Development Workflow

This skill guides AI agents through every phase of development on `exam-app-backend`, enforcing the repository's verified Spring Boot architecture, 4-layer Hybrid Access Control, database changelog discipline, and coding rules via progressive disclosure.

## Documentation Decision Tree (Read Before Implementing)

Load only the references relevant to the current task:

| Task Type | Mandatory References to Read |
| :--- | :--- |
| **All tasks (architecture & patterns)** | [architecture.md](./references/architecture.md) |
| **Code quality, review, refactor, SQL/JPA, testing** | [code-quality-rules.md](./references/code-quality-rules.md) |
| **Backend conventions, RBAC & mandatory rules** | [project_rules.md](../../../project_rules.md) |
| **System roles, 23 RBAC permissions & use cases** | [TONG_QUAN_HE_THONG_VA_LUONG_HOAT_DONG.md](../../../docs/TONG_QUAN_HE_THONG_VA_LUONG_HOAT_DONG.md) |
| **Security architecture, crypto, SoD & proctoring** | [PLAN_TRIEN_KHAI_DE_THI_AN_TOAN.md](../../../PLAN_TRIEN_KHAI_DE_THI_AN_TOAN.md) |
| **Database schema, columns, constraints & history** | [DB_CHANGELOG.md](../../../DB_CHANGELOG.md) and [dbChangeLog.sql](../../../dbChangeLog.sql) |
| **Recent features, refactors & task history** | [FEATURE_CHANGELOG.md](../../../FEATURE_CHANGELOG.md) |

> [!NOTE]
> `api-doc.md`, `project_skills.md` (Section 10), and `docs/project_function_and_system_design.md` contain partially outdated details (for example, old `@PreAuthorize` notes or 3-role descriptions). Always treat the current Java source code, `docs/TONG_QUAN_HE_THONG_VA_LUONG_HOAT_DONG.md`, and [architecture.md](./references/architecture.md) as the source of truth.

## Mandatory 9-Step Workflow

### 1. UNDERSTAND
- Clarify the functional requirement, affected roles (`ADMIN`, `TEACHER`, `APPROVER`, `STUDENT`), and security/data constraints.
- Check whether `ExamApplication` (Android client) depends on the affected REST or STOMP contract.

### 2. EXPLORE
- Inspect the relevant `controller/`, `service/`, `repository/`, `entity/`, `payload/`, and `security/` classes.
- Trace request entry, permission annotation (`@RequirePermission`), ownership checks, transaction boundaries, and `@Scheduled` side effects.

### 3. ANALYZE
- **Bug fixes**: Pinpoint root cause (e.g., missing permission guard, transaction rollback discarding lockout state, N+1 query, optimistic locking conflict, status transition violation).
- **New features / optimizations**: Evaluate minimal changes compatible with Java 11, Spring Boot 2.7.14, MySQL 8.0, and H2 test execution.
- Identify regression risks across auth, Maker-Checker integrity, releases, and live proctoring.

### 4. READ STANDARDS
- Use the **Documentation Decision Tree** above to read only the reference files relevant to your task before writing code.

### 5. PLAN
- List files to modify/create, required `PermissionConstants` or ownership checks, DTO validation (`javax.validation`), and whether `dbChangeLog.sql` + `DB_CHANGELOG.md` require updates.
- Do not introduce unapproved frameworks or dependencies (e.g., MapStruct, Redis, Flyway) unless explicitly requested.

### 6. IMPLEMENT
- Follow `controller -> service -> repository -> entity` with constructor injection and `ApiResponse<T>` responses.
- Keep edits minimal and preserve existing security boundaries and business logic.
- Update `dbChangeLog.sql` and `DB_CHANGELOG.md` for any schema change, and `FEATURE_CHANGELOG.md` for any feature, refactor, or business-logic change.

### 7. VERIFY
Run verification commands from the repository root (`d:\exam-app-backend`):
```powershell
.\mvnw.cmd test
```
- Use `.\mvnw.cmd test -Dtest=ClassName` for fast iteration during debugging, then run the full `.\mvnw.cmd test` suite before finishing.
- Check H2 test compatibility, `ProdFailFastSecurityTest`, and API backward compatibility.

### 8. REVIEW
Perform a self-review against:
- [code-quality-rules.md](./references/code-quality-rules.md) (security guards, SQL/JPA performance, exception handling, logging redaction, testing).
- [project_rules.md](../../../project_rules.md) (Spring Boot 2.7.x/Java 11 rules, `ApiResponse<T>`, RBAC, changelogs).
- Confirm no secrets from `.env` or unredacted sensitive data appear in code, logs, or docs.

### 9. REPORT
- Summarize root cause or design decisions.
- List all modified/created files (including changelogs).
- Explain the implementation concisely.
- Report exact Maven commands run and observed test results (passed/failed/skipped counts).
- Clearly call out remaining risks, assumptions, or environment-dependent checks (such as MySQL `prod` `ddl-auto: validate` verification).
