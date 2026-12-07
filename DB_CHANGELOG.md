# NHẬT KÝ THAY ĐỔI CƠ SỞ DỮ LIỆU (DATABASE CHANGELOG)

> **Dự án**: Hệ thống Phê duyệt & Phát hành Đề thi An toàn (Exam Application & Backend)  
> **Hệ quản trị CSDL**: MySQL 8.x  
> **Quy tắc**: Mọi thay đổi schema (thêm bảng, sửa cột, xóa cột, thêm khóa ngoại, index) hoặc seed data **BẮT BUỘC** phải được ghi lại vào tài liệu này và file SQL tương ứng `dbChangeLog.sql`.

---

## 1. QUY CHUẨN GHI LOG THAY ĐỔI DB
Mỗi lần thay đổi cấu trúc DB, lập trình viên/AI cần ghi một mục mới với cấu trúc:
1. **Mã phiên bản (Version)**: Ví dụ `v1.1.0-add-refresh-tokens`, `v1.2.0-exam-versioning`.
2. **Ngày thực hiện**: `YYYY-MM-DD`.
3. **Mục đích & Lý do**: Giải thích rõ ràng tại sao cần thay đổi.
4. **Câu lệnh SQL thực thi (DDL / DML)**.
5. **Câu lệnh khôi phục (Rollback SQL)** nếu cần hoàn tác.
6. **Entities JPA bị ảnh hưởng**.

---

## 2. BẢNG TỔNG HỢP CÁC PHIÊN BẢN DATABASE

| Phiên bản | Ngày | Người thực hiện | Tóm tắt thay đổi | Trạng thái |
| :--- | :---: | :---: | :--- | :---: |
| `v1.0.0` | 2026-10-01 | Team | Khởi tạo schema ban đầu (`database_schema.sql`): users, roles, permissions, questions, exams, audit_logs,... | **Đã áp dụng** |
| `v1.1.0` | 2026-11-23 | Team | Bổ sung bảng `refresh_tokens`, trường khóa tài khoản `failed_login_attempts`, `locked_until` trong `users`. | **Đã áp dụng** |
| `v1.2.0` | 2026-11-24 | Team | Bổ sung bảng `exam_versions` (version_no, status, integrity_tag) & khóa sửa đổi đề thi. | **Đã áp dụng** |
| `v1.2.1` | 2026-11-24 | Team | Áp dụng mã hóa trường dữ liệu CSDL (AES-256-GCM) cho `Question` và `Answer`. | **Đã áp dụng** |
| `v1.3.0` | 2026-11-25 | Team | Bổ sung bảng `exam_approvals` (Maker-Checker CHECK constraint), role `APPROVER` & 6 permissions mới (`exam:submitReview`, `exam:review`, `exam:approve`, `exam:reject`, `exam:release`, `exam:revoke`). | **Đã áp dụng** |
| `v1.4.0` | 2026-12-02 | Team | Bổ sung bảng `exam_releases` (phát hành theo lớp, khung giờ và thu hồi khẩn cấp). | **Đã áp dụng** |
| `v1.5.0` | 2026-12-07 | Team | Bổ sung cột `bound_device_id` vào bảng `exam_results` phục vụ Device Binding (`TASK-T16`). | **Đã áp dụng** |
| `v1.6.0` | 2026-12-07 | Team | Bổ sung cột `mfa_enabled` và `mfa_secret` (mã hóa AES-256-GCM) vào bảng `users` phục vụ TOTP 2FA (`TASK-T14`). | **Đã áp dụng** |
| `v1.7.0` | 2026-12-07 | Team | Bổ sung cột `description` (TEXT, NULL) vào bảng `audit_logs` để lưu mô tả tiếng Việt của nhật ký audit (`TASK-T17`). | **Chờ áp dụng** |

---

## 3. CHI TIẾT CÁC BẢN CẬP NHẬT DB

### [v1.1.0] - Bảo mật tài khoản & Cơ chế Refresh Token
* **Ngày**: 2026-11-23
* **Task liên quan**: `TASK-S6-A`, `TASK-S6-B`
* **Mục đích**:
  * Hạn chế tấn công Brute-force: Thêm trường đếm số lần đăng nhập sai và thời điểm tạm khóa.
  * Hỗ trợ Refresh Token Rotation (RTR): Bảng lưu trữ băm token và vết xoay vòng.
* **SQL DDL**:
```sql
-- 1. Thêm trường chống brute-force vào bảng users
ALTER TABLE `users`
    ADD COLUMN `failed_attempts` INT NOT NULL DEFAULT 0 AFTER `status`,
    ADD COLUMN `locked_until` DATETIME NULL DEFAULT NULL AFTER `failed_attempts`;

-- 2. Tạo bảng refresh_tokens
CREATE TABLE IF NOT EXISTS `refresh_tokens` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `user_id` BIGINT NOT NULL,
    `token_hash` VARCHAR(64) NOT NULL UNIQUE,
    `expires_at` DATETIME NOT NULL,
    `revoked_at` DATETIME NULL DEFAULT NULL,
    `replaced_by_token_hash` VARCHAR(64) NULL DEFAULT NULL,
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT `fk_refresh_tokens_user` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE,
    INDEX `idx_refresh_tokens_hash` (`token_hash`),
    INDEX `idx_refresh_tokens_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```
* **Rollback SQL**:
```sql
DROP TABLE IF EXISTS `refresh_tokens`;
ALTER TABLE `users` DROP COLUMN `locked_until`, DROP COLUMN `failed_attempts`;
```
* **Entities JPA liên quan**:
  * Sửa: `com.android.app.exam_app_backend.entity.User`
  * Tạo mới: `com.android.app.exam_app_backend.entity.RefreshToken`

### [v1.2.0] - Quản lý phiên bản đề thi & Khóa sửa đổi (TASK-T2)
* **Ngày**: 2026-11-24
* **Task liên quan**: `TASK-T2`
* **Mục đích**:
  * Quản lý vòng đời trạng thái đề thi (`DRAFT`, `SUBMITTED`, `CHANGES_REQUESTED`,...).
  * Khóa hoàn toàn việc sửa/xóa đề hoặc câu hỏi khi đề đã nộp duyệt.
  * Hỗ trợ Optimistic Locking (`entity_version`) chống race condition.
* **SQL DDL**:
```sql
CREATE TABLE IF NOT EXISTS `exam_versions` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `exam_id` BIGINT NOT NULL,
    `version_no` INT NOT NULL,
    `status` VARCHAR(30) NOT NULL DEFAULT 'DRAFT',
    `notes` TEXT NULL,
    `integrity_tag` VARCHAR(128) NULL,
    `entity_version` BIGINT DEFAULT 0,
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT `uk_exam_version_no` UNIQUE (`exam_id`, `version_no`),
    CONSTRAINT `fk_exam_versions_exam` FOREIGN KEY (`exam_id`) REFERENCES `exams` (`id`) ON DELETE CASCADE,
    INDEX `idx_exam_versions_exam_id` (`exam_id`),
    INDEX `idx_exam_versions_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE `exams`
    ADD COLUMN `current_version_id` BIGINT NULL AFTER `created_by`,
    ADD COLUMN `entity_version` BIGINT DEFAULT 0 AFTER `current_version_id`,
    ADD CONSTRAINT `fk_exams_current_version` FOREIGN KEY (`current_version_id`) REFERENCES `exam_versions` (`id`) ON DELETE SET NULL;
```
* **Rollback SQL**:
```sql
ALTER TABLE `exams` DROP FOREIGN KEY `fk_exams_current_version`;
ALTER TABLE `exams` DROP COLUMN `entity_version`, DROP COLUMN `current_version_id`;
DROP TABLE IF EXISTS `exam_versions`;
```
* **Entities JPA liên quan**:
  * Sửa: `com.android.app.exam_app_backend.entity.Exam`
  * Tạo mới: `com.android.app.exam_app_backend.entity.ExamVersion`, `com.android.app.exam_app_backend.entity.enums.ExamStatus`

### [v1.2.1] - Mã hóa dữ liệu trường CSDL bằng AES-256-GCM (TASK-T6)
* **Ngày**: 2026-11-24
* **Task liên quan**: `TASK-T6`
* **Mục đích**:
  * Mã hóa nội dung câu hỏi (`Question.content`), đáp án (`Answer.content`), và giải thích (`Answer.explanation`) bằng AES-256-GCM.
  * Ngăn ngừa rò rỉ đề thi khi dump database hoặc bị truy cập trái phép trực tiếp vào DB.
  * Tương thích ngược: dữ liệu plaintext cũ vẫn đọc được bình thường.
* **SQL DDL**:
  * Không thay đổi DDL bảng (sử dụng cột `TEXT` sẵn có trong schema).
* **Entities JPA liên quan**:
  * Sửa: `com.android.app.exam_app_backend.entity.Question`, `com.android.app.exam_app_backend.entity.Answer`
  * Tạo mới: `com.android.app.exam_app_backend.security.crypto.AesGcmAttributeConverter`, `com.android.app.exam_app_backend.security.crypto.CryptoKeyProvider`

### [v1.3.0] - Phê duyệt Maker-Checker, Role APPROVER & Permissions (TASK-T1, TASK-T3)
* **Ngày**: 2026-11-25
* **Task liên quan**: `TASK-T1`, `TASK-T3`, `TASK-T4`, `TASK-T7`
* **Mục đích**:
  * Lưu trữ lịch sử quyết định phê duyệt đề thi dạng append-only (`exam_approvals`).
  * Áp đặt ràng buộc Maker-Checker (`approver_id <> creator_id`) ngay tại tầng CSDL bằng CHECK constraint.
  * Bổ sung role `APPROVER` và các permission tách biệt luồng duyệt/phát hành/thu hồi đề.
* **SQL DDL / DML**:
```sql
CREATE TABLE IF NOT EXISTS `exam_approvals` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `exam_version_id` BIGINT NOT NULL,
    `approver_id` BIGINT NOT NULL,
    `creator_id` BIGINT NOT NULL,
    `decision` VARCHAR(30) NOT NULL,
    `comment` TEXT NULL,
    `decided_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT `chk_exam_approvals_maker_checker` CHECK (`approver_id` <> `creator_id`),
    CONSTRAINT `fk_exam_approvals_version` FOREIGN KEY (`exam_version_id`) REFERENCES `exam_versions` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_exam_approvals_approver` FOREIGN KEY (`approver_id`) REFERENCES `users` (`id`),
    INDEX `idx_exam_approvals_version_id` (`exam_version_id`),
    INDEX `idx_exam_approvals_approver_id` (`approver_id`),
    INDEX `idx_exam_approvals_decision` (`decision`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```
* **Rollback SQL**:
```sql
DROP TABLE IF EXISTS `exam_approvals`;
```
* **Entities JPA liên quan**:
  * Tạo mới: `com.android.app.exam_app_backend.entity.ExamApproval`, `com.android.app.exam_app_backend.entity.enums.ApprovalDecision`
  * Sửa: `com.android.app.exam_app_backend.entity.AuditLog` (bổ sung `@Immutable` và `@PreUpdate/@PreRemove`)

### [v1.4.0] - Quản lý Phát hành & Thu hồi Đề thi An toàn (TASK-T5)
* **Ngày**: 2026-12-02
* **Task liên quan**: `TASK-T5`
* **Mục đích**:
  * Quản lý phát hành phiên bản đề thi đã được `APPROVED` theo từng lớp/nhóm thí sinh (`student_group_id`) và khung giờ (`start_time`, `end_time`).
  * Hỗ trợ thu hồi khẩn cấp (`REVOKED`), hủy hiệu lực phiên làm bài đang diễn ra và lưu vết người thu hồi, thời điểm, lý do.
  * Hỗ trợ Optimistic Locking (`entity_version`).
* **SQL DDL**:
```sql
CREATE TABLE IF NOT EXISTS `exam_releases` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `exam_version_id` BIGINT NOT NULL,
    `student_group_id` BIGINT NOT NULL,
    `start_time` DATETIME NOT NULL,
    `end_time` DATETIME NOT NULL,
    `status` VARCHAR(30) NOT NULL DEFAULT 'RELEASED',
    `released_by` BIGINT NOT NULL,
    `released_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `revoked_by` BIGINT NULL,
    `revoked_at` DATETIME NULL,
    `revoke_reason` TEXT NULL,
    `entity_version` BIGINT DEFAULT 0,
    `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT `fk_exam_releases_version` FOREIGN KEY (`exam_version_id`) REFERENCES `exam_versions` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_exam_releases_group` FOREIGN KEY (`student_group_id`) REFERENCES `student_groups` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_exam_releases_released_by` FOREIGN KEY (`released_by`) REFERENCES `users` (`id`),
    CONSTRAINT `fk_exam_releases_revoked_by` FOREIGN KEY (`revoked_by`) REFERENCES `users` (`id`),
    INDEX `idx_exam_releases_version_id` (`exam_version_id`),
    INDEX `idx_exam_releases_group_id` (`student_group_id`),
    INDEX `idx_exam_releases_status` (`status`),
    INDEX `idx_exam_releases_window` (`start_time`, `end_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```
* **Rollback SQL**:
```sql
DROP TABLE IF EXISTS `exam_releases`;
```
* **Entities JPA liên quan**:
  * Tạo mới: `com.android.app.exam_app_backend.entity.ExamRelease`, `com.android.app.exam_app_backend.entity.enums.ReleaseStatus`
  * Sửa: `com.android.app.exam_app_backend.service.ExamService` (chuyển luồng học sinh sang đối chiếu `ExamRelease`)

### [v1.5.0] - Ràng buộc Thiết bị Phiên thi (Device Binding — TASK-T16)
* **Ngày**: 2026-12-07
* **Task liên quan**: `TASK-T16`
* **Mục đích**:
  * Lưu `bound_device_id` gắn với mỗi lượt làm bài thi `DOING` trong `exam_results` để chặn hành vi đăng nhập/nộp bài hộ từ thiết bị thứ 2.
* **SQL DDL**:
```sql
ALTER TABLE `exam_results`
    ADD COLUMN `bound_device_id` VARCHAR(128) NULL AFTER `attempt_number`,
    ADD INDEX `idx_exam_results_bound_device_id` (`bound_device_id`);
```
* **Rollback SQL**:
```sql
ALTER TABLE `exam_results`
    DROP INDEX `idx_exam_results_bound_device_id`,
    DROP COLUMN `bound_device_id`;
```
* **Entities JPA liên quan**:
  * Sửa: `com.android.app.exam_app_backend.entity.ExamResult`

### [v1.6.0] - Xác thực Đa yếu tố MFA / TOTP 2FA (TASK-T14)
* **Ngày**: 2026-12-07
* **Task liên quan**: `TASK-T14`
* **Mục đích**:
  * Lưu trạng thái bật 2FA (`mfa_enabled`) và khóa bí mật TOTP Base32 đã mã hóa AES-256-GCM (`mfa_secret`) cho hai vai trò đặc quyền `ADMIN` và `APPROVER`.
* **SQL DDL**:
```sql
ALTER TABLE `users`
    ADD COLUMN `mfa_enabled` BOOLEAN NOT NULL DEFAULT FALSE AFTER `locked_until`,
    ADD COLUMN `mfa_secret` TEXT NULL AFTER `mfa_enabled`;
```
* **Rollback SQL**:
```sql
ALTER TABLE `users`
    DROP COLUMN `mfa_secret`,
    DROP COLUMN `mfa_enabled`;
```
* **Entities JPA liên quan**:
  * Sửa: `com.android.app.exam_app_backend.entity.User`
### [v1.7.0] - Mô tả nhật ký audit (TASK-T17)
* **Ngày**: 2026-12-07
* **Task liên quan**: `TASK-T17`
* **Mục đích**:
  * Lưu câu mô tả tiếng Việt do server sinh cho mỗi bản ghi audit (ví dụ: Phê duyệt đề thi "X" (v2)). Bản ghi cũ giữ `description = NULL` (bảng bất biến, không backfill).
* **SQL DDL**:
```sql
ALTER TABLE `audit_logs`
    ADD COLUMN `description` TEXT NULL AFTER `reason`;
```
* **Rollback SQL**:
```sql
ALTER TABLE `audit_logs`
    DROP COLUMN `description`;
```
* **Entities JPA liên quan**:
  * Sửa: `com.android.app.exam_app_backend.entity.AuditLog`
* **Lưu ý triển khai**: Prod chạy `ddl-auto: validate` nên PHẢI chạy DDL trước khi deploy backend mới.
