# TÀI LIỆU CƠ SỞ DỮ LIỆU & MÔ HÌNH QUAN HỆ (ERD)

> **Hệ quản trị CSDL**: MySQL 8.0 (`school_exam_db`, `utf8mb4_unicode_ci`, `InnoDB`)  
> **Cập nhật tới phiên bản Schema**: `v1.6.0` (Hoàn thiện sau Phase 1 $\rightarrow$ Phase 7: RBAC, Refresh Token, Exam Versioning, AES-256-GCM, Maker-Checker, Exam Release, Device Binding, MFA TOTP 2FA)  
> **Lưu trữ phụ trợ tốc độ cao**: Redis 7 (`exam:ratelimit:auth:*`, `exam:denylist:jwt:*`, `exam:session:active:*`, `exam:denylist:jwt:mfa:otp:*`)

---

## 1. TỔNG QUAN CÁC NHÓM BẢNG (22 BẢNG)

Cơ sở dữ liệu `school_exam_db` gồm **22 bảng** (20 bảng thực thể chính + 2 bảng trung gian `role_permissions`, `exam_groups`), được tổ chức thành **6 nhóm nghiệp vụ**:

1. **Xác thực, Người dùng & Phân quyền RBAC (6 bảng)**: `users`, `roles`, `permissions`, `role_permissions`, `user_roles`, `refresh_tokens`.
2. **Danh mục & Lớp học (4 bảng)**: `subjects`, `topics`, `student_groups`, `student_group_members`.
3. **Ngân hàng Câu hỏi — Mã hóa AES-256-GCM (2 bảng)**: `questions`, `answers`.
4. **Đề thi, Phiên bản, Phê duyệt Maker-Checker & Phát hành (6 bảng)**: `exams`, `exam_groups`, `exam_questions`, `exam_versions`, `exam_approvals`, `exam_releases`.
5. **Làm bài thi & Chấm điểm (2 bảng)**: `exam_results`, `student_responses`.
6. **Giám sát Phòng thi & Nhật ký Kiểm toán Bất biến (2 bảng)**: `proctoring_events`, `audit_logs` *(cùng bảng `activity_logs` lưu vết thao tác chung)*.

---

## 2. SƠ ĐỒ QUAN HỆ THỰC THỂ (ERD)

```mermaid
erDiagram
    users ||--o{ user_roles : "has"
    roles ||--o{ user_roles : "assigned_to"
    roles ||--o{ role_permissions : "grants"
    permissions ||--o{ role_permissions : "granted_by"
    users ||--o{ refresh_tokens : "owns"

    users ||--o{ student_group_members : "belongs_to"
    student_groups ||--o{ student_group_members : "contains"

    subjects ||--o{ topics : "has"
    subjects ||--o{ questions : "categorizes"
    topics ||--o{ questions : "classifies"
    users ||--o{ questions : "creates"
    questions ||--o{ answers : "has"

    users ||--o{ exams : "creates"
    exams ||--o{ exam_questions : "includes"
    questions ||--o{ exam_questions : "used_in"
    exams ||--o{ exam_groups : "assigned_to"
    student_groups ||--o{ exam_groups : "receives"

    exams ||--o{ exam_versions : "versions"
    exam_versions ||--o{ exam_approvals : "reviewed_by"
    users ||--o{ exam_approvals : "approver"
    exam_versions ||--o{ exam_releases : "released_as"
    student_groups ||--o{ exam_releases : "target_group"

    exams ||--o{ exam_results : "attempts"
    users ||--o{ exam_results : "student"
    exam_results ||--o{ student_responses : "answers"
    questions ||--o{ student_responses : "for_question"

    exams ||--o{ proctoring_events : "monitors"
    users ||--o{ proctoring_events : "student"
    users ||--o{ audit_logs : "actor"
```

---

## 3. MÔ TẢ CHI TIẾT TỪNG BẢNG VÀ CÁC TRƯỜNG

### Nhóm 1: Xác thực, Người dùng & Phân quyền RBAC

#### 1.1. Bảng `users`
Lưu thông tin tài khoản của 4 vai trò (`ADMIN`, `TEACHER`, `APPROVER`, `STUDENT`), trạng thái khóa chống brute-force và cấu hình MFA 2FA.

| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính người dùng |
| `username` | `VARCHAR(50)` | NOT NULL, UNIQUE | Tên đăng nhập duy nhất |
| `password_hash` | `VARCHAR(255)` | NOT NULL | Mật khẩu đã băm bằng BCrypt |
| `full_name` | `VARCHAR(255)` | NOT NULL | Họ và tên hiển thị |
| `email` | `VARCHAR(255)` | UNIQUE | Địa chỉ email |
| `phone` | `VARCHAR(20)` | NULL | Số điện thoại |
| `student_id` | `VARCHAR(20)` | UNIQUE | Mã số sinh viên / học sinh (tự sinh cho `STUDENT`) |
| `employee_code` | `VARCHAR(20)` | UNIQUE | Mã cán bộ / giáo viên |
| `status` | `ENUM` | DEFAULT `'ACTIVE'` | Trạng thái tài khoản (`ACTIVE`, `LOCKED`, `PENDING`) |
| `failed_login_attempts` | `INT` | DEFAULT `0` | Số lần đăng nhập/OTP sai liên tiếp (chống brute-force) |
| `locked_until` | `DATETIME` | NULL | Thời điểm tự mở khóa (khóa 15 phút khi sai 5 lần) |
| `mfa_enabled` | `BOOLEAN` | NOT NULL, DEFAULT `FALSE` | Cờ bật/tắt xác thực 2 lớp TOTP 2FA (`ADMIN`, `APPROVER`) |
| `mfa_secret` | `TEXT` | NULL, **AES-256-GCM** | Khóa bí mật TOTP Base32 đã mã hóa (`ENC:...`) qua `AesGcmAttributeConverter` |
| `created_at`, `updated_at` | `DATETIME` | NOT NULL | Thời điểm tạo / cập nhật bản ghi |

#### 1.2. Bảng `roles`
| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính vai trò |
| `name` | `VARCHAR(50)` | NOT NULL, UNIQUE | Tên vai trò (`ADMIN`, `TEACHER`, `APPROVER`, `STUDENT`) |
| `description` | `VARCHAR(255)` | NULL | Mô tả vai trò |

#### 1.3. Bảng `permissions`
| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính quyền chi tiết |
| `name` | `VARCHAR(100)` | NOT NULL, UNIQUE | Mã quyền dạng `resource:action` (23 quyền, vd: `exam:approve`, `exam:release`) |
| `description` | `VARCHAR(255)` | NULL | Mô tả ý nghĩa quyền |

#### 1.4. Bảng `role_permissions` *(Bảng trung gian N–N)*
| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `role_id` | `BIGINT` | PK, FK $\rightarrow$ `roles.id` | Vai trò được cấp quyền |
| `permission_id` | `BIGINT` | PK, FK $\rightarrow$ `permissions.id` | Quyền chi tiết gắn cho vai trò |

#### 1.5. Bảng `user_roles`
| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính |
| `user_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `users.id` | Người dùng được gán vai trò |
| `role_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `roles.id` | Vai trò được gán |
| `scope_id` | `BIGINT` | NULL | Phạm vi tùy chọn (lớp/khoa) |
| `assigned_by` | `VARCHAR(50)` | NULL | Người thực hiện gán vai trò |
| `assigned_at` | `DATETIME` | DEFAULT NOW | Thời điểm gán |

#### 1.6. Bảng `refresh_tokens`
Quản lý Refresh Token Rotation (RTR — hạn 7 ngày) và phát hiện tái sử dụng token bị đánh cắp (Reuse Detection).

| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính |
| `user_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `users.id` | Chủ sở hữu token |
| `token_hash` | `VARCHAR(64)` | NOT NULL, UNIQUE, INDEX | Chuỗi băm **SHA-256** của Refresh Token (không lưu plaintext) |
| `expires_at` | `DATETIME` | NOT NULL | Thời điểm hết hạn (7 ngày) |
| `revoked_at` | `DATETIME` | NULL | Thời điểm bị thu hồi (Logout / Rotation / Reuse / Lock) |
| `replaced_by_token_hash` | `VARCHAR(64)` | NULL | Hash của token mới thay thế trong chuỗi xoay vòng |
| `created_at`, `updated_at` | `DATETIME` | NOT NULL | Dấu thời gian |

---

### Nhóm 2: Danh mục & Lớp học

#### 2.1. Bảng `subjects`
| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính môn học |
| `name` | `VARCHAR(100)` | NOT NULL, UNIQUE | Tên môn học |
| `description` | `TEXT` | NULL | Mô tả môn học |

#### 2.2. Bảng `topics`
| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính chủ đề / chương |
| `subject_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `subjects.id` | Thuộc môn học nào |
| `name` | `VARCHAR(150)` | NOT NULL | Tên chủ đề |
| `description` | `TEXT` | NULL | Mô tả chủ đề |

#### 2.3. Bảng `student_groups`
| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính lớp / nhóm thí sinh |
| `name` | `VARCHAR(100)` | NOT NULL, UNIQUE | Tên lớp (vd: `CNTT-K18A`) |
| `description` | `TEXT` | NULL | Mô tả lớp |

#### 2.4. Bảng `student_group_members`
| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính |
| `group_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `student_groups.id` | Lớp học |
| `user_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `users.id` | Học sinh thuộc lớp (căn cứ kiểm tra quyền nhận `ExamRelease`) |

---

### Nhóm 3: Ngân hàng Câu hỏi (Mã hóa Trường Dữ liệu AES-256-GCM)

#### 3.1. Bảng `questions`
| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính câu hỏi |
| `subject_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `subjects.id` | Môn học (plaintext để lọc/index) |
| `topic_id` | `BIGINT` | NULL, FK $\rightarrow$ `topics.id` | Chủ đề (plaintext để lọc) |
| `content` | `TEXT` | NOT NULL, **AES-256-GCM** | Nội dung câu hỏi đã mã hóa (`ENC:...`) trong CSDL |
| `type` | `ENUM` | NOT NULL | Loại câu hỏi (`SINGLE`, `MULTIPLE`, `TRUE_FALSE`, `FILL_BLANK`) |
| `difficulty` | `ENUM` | NOT NULL | Độ khó (`EASY`, `MEDIUM`, `HARD`) |
| `image_url`, `audio_url`, `video_url` | `VARCHAR(500)` | NULL | Đường dẫn media đính kèm (ảnh upload đã đổi tên UUID) |
| `created_by` | `BIGINT` | FK $\rightarrow$ `users.id` | Giáo viên tạo câu hỏi |

#### 3.2. Bảng `answers`
| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính phương án trả lời |
| `question_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `questions.id` | Thuộc câu hỏi nào |
| `content` | `TEXT` | NOT NULL, **AES-256-GCM** | Nội dung đáp án đã mã hóa (`ENC:...`) |
| `is_correct` | `BOOLEAN` | NOT NULL | Đáp án đúng (`true`) hay sai (`false`) |
| `explanation` | `TEXT` | NULL, **AES-256-GCM** | Giải thích đáp án đã mã hóa (`ENC:...`) |

---

### Nhóm 4: Đề thi, Phiên bản, Phê duyệt Maker-Checker & Phát hành

#### 4.1. Bảng `exams`
| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính đề thi |
| `code` | `VARCHAR(30)` | NOT NULL, UNIQUE | Mã đề thi tự sinh (vd: `EX-8A1F2C90`) |
| `title` | `VARCHAR(255)` | NOT NULL | Tên đề thi |
| `duration_minutes` | `INT` | NOT NULL | Thời lượng làm bài (phút) |
| `score_per_question` | `DECIMAL(5,2)` | DEFAULT `1.00` | Điểm mặc định mỗi câu |
| `start_time`, `end_time` | `DATETIME` | NULL | Khung giờ mặc định (khi phát hành sẽ ưu tiên khung giờ của `exam_releases`) |
| `max_attempts` | `INT` | DEFAULT `1` | Số lượt làm bài tối đa |
| `shuffle_questions`, `shuffle_answers` | `BOOLEAN` | DEFAULT `FALSE` | Bật/tắt trộn câu hỏi & đáp án |
| `show_answers_after_submit` | `BOOLEAN` | DEFAULT `FALSE` | Cho phép học sinh xem đáp án đúng sau khi nộp bài hay không |
| `created_by` | `BIGINT` | FK $\rightarrow$ `users.id` | Giáo viên chủ sở hữu đề (căn cứ Anti-IDOR & Maker-Checker) |
| `current_version_id` | `BIGINT` | FK $\rightarrow$ `exam_versions.id` | Trỏ tới phiên bản đề thi hiện hành |
| `entity_version` | `BIGINT` | `@Version` | Khóa lạc quan (Optimistic Locking) |

#### 4.2. Bảng `exam_groups` *(Bảng trung gian N–N)*
Liên kết mặc định giữa `exams.id` và `student_groups.id`.

#### 4.3. Bảng `exam_questions`
| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính |
| `exam_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `exams.id` | Đề thi |
| `question_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `questions.id` | Câu hỏi trong đề |
| `order_index` | `INT` | NOT NULL | Thứ tự câu hỏi cố định (dùng để sắp xếp Canonical JSON khi tính HMAC) |
| `score` | `DECIMAL(5,2)` | NOT NULL | Điểm riêng của câu hỏi trong đề |

#### 4.4. Bảng `exam_versions`
| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính phiên bản |
| `exam_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `exams.id` | Đề thi gốc |
| `version_no` | `INT` | NOT NULL | Số thứ tự phiên bản (`1`, `2`, `3`...), tự tăng khi `CHANGES_REQUESTED` |
| `status` | `VARCHAR(30)` | NOT NULL | Trạng thái vòng đời (`DRAFT`, `SUBMITTED`, `IN_REVIEW`, `CHANGES_REQUESTED`, `APPROVED`, `REJECTED`, `SCHEDULED`, `RELEASED`, `REVOKED`) |
| `integrity_tag` | `VARCHAR(128)` | NULL | Chữ ký toàn vẹn **HMAC-SHA256** của Canonical JSON được sinh khi `APPROVED` |
| `notes` | `TEXT` | NULL | Ghi chú trạng thái / phản hồi |
| `entity_version` | `BIGINT` | `@Version` | Optimistic Locking |

#### 4.5. Bảng `exam_approvals` *(Append-only + Maker-Checker Constraint)*
| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính lịch sử duyệt |
| `exam_version_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `exam_versions.id` | Phiên bản được thẩm định |
| `approver_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `users.id` | Người phê duyệt (`APPROVER`/`ADMIN`) |
| `creator_id` | `BIGINT` | NOT NULL | ID người tạo đề (ràng buộc `CHECK (approver_id <> creator_id)` ngay trong MySQL) |
| `decision` | `VARCHAR(30)` | NOT NULL | Quyết định (`IN_REVIEW`, `APPROVED`, `REJECTED`, `CHANGES_REQUESTED`) |
| `comment` | `TEXT` | NULL | Nhận xét phê duyệt (bắt buộc $\ge 10$ ký tự khi Reject / Request Changes) |
| `decided_at` | `DATETIME` | NOT NULL | Thời điểm ra quyết định |

#### 4.6. Bảng `exam_releases`
| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính đợt phát hành |
| `exam_version_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `exam_versions.id` | Phiên bản đề đã `APPROVED` được phát hành |
| `student_group_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `student_groups.id` | Lớp / nhóm thí sinh được phép thi |
| `start_time`, `end_time` | `DATETIME` | NOT NULL, INDEX | Khung giờ mở và đóng ca thi |
| `status` | `VARCHAR(30)` | NOT NULL | Trạng thái (`SCHEDULED`, `RELEASED`, `CLOSED`, `REVOKED`) |
| `released_by`, `released_at` | `BIGINT`, `DATETIME` | NOT NULL | Người & thời điểm phát hành |
| `revoked_by`, `revoked_at`, `revoke_reason` | `BIGINT`, `DATETIME`, `TEXT` | NULL | Người, thời điểm & lý do thu hồi khẩn cấp ($\ge 5$ ký tự) |
| `entity_version` | `BIGINT` | `@Version` | Optimistic Locking |

---

### Nhóm 5: Làm bài thi & Chấm điểm

#### 5.1. Bảng `exam_results`
| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính lượt làm bài |
| `student_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `users.id` | Thí sinh |
| `exam_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `exams.id` | Đề thi |
| `score` | `DECIMAL(5,2)` | NULL | Tổng điểm chấm tự động |
| `status` | `ENUM` | DEFAULT `'DOING'` | Trạng thái lượt thi (`DOING`, `SUBMITTED`, `CANCELLED` khi bị thu hồi đề) |
| `started_at`, `submitted_at` | `DATETIME` | NULL | Thời điểm bắt đầu & nộp bài |
| `attempt_number` | `INT` | NOT NULL, DEFAULT `1` | Lần thi thứ mấy |
| `bound_device_id` | `VARCHAR(128)` | NULL, INDEX | Mã thiết bị (`X-Device-Id`) khóa chặt với lượt thi `DOING` (**Device Binding**) |

#### 5.2. Bảng `student_responses`
| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính |
| `result_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `exam_results.id` | Thuộc lượt làm bài nào |
| `question_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `questions.id` | Câu hỏi tương ứng |
| `selected_answer_ids` | `VARCHAR(255)` | NULL | Danh sách ID đáp án học sinh chọn (phân cách bằng dấu phẩy) |
| `fill_content` | `TEXT` | NULL | Nội dung trả lời cho câu hỏi điền khuyết (`FILL_BLANK`) |
| `last_saved_at` | `DATETIME` | NULL | Thời điểm lưu gần nhất |

---

### Nhóm 6: Giám sát Phòng thi & Nhật ký Kiểm toán Bất biến

#### 6.1. Bảng `proctoring_events`
| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính sự kiện giám sát |
| `exam_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `exams.id` | Đề thi đang diễn ra |
| `student_id` | `BIGINT` | NOT NULL, FK $\rightarrow$ `users.id` | Thí sinh phát sinh sự kiện |
| `event_type` | `VARCHAR(50)` | NOT NULL | Loại sự kiện chuẩn hóa (`APP_BACKGROUND`, `APP_FOREGROUND`, `SCREENSHOT_ATTEMPT`, `SPLIT_SCREEN_DETECTED`, `CONNECTION_LOST`, `CONNECTION_RESTORED`, `DEVICE_MISMATCH_DETECTED`, `KIOSK_EXITED`) |
| `details` | `TEXT` | NULL | Chi tiết mô tả sự kiện (kích thước màn hình, thiết bị, ngữ cảnh) |
| `created_at` | `DATETIME` | NOT NULL | Thời điểm máy chủ ghi nhận |

#### 6.2. Bảng `audit_logs` *(Bất biến — `@Immutable`, `INSERT ONLY`)*
| Tên cột | Kiểu dữ liệu | Ràng buộc | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `id` | `BIGINT` | PK, AUTO_INCREMENT | Khóa chính nhật ký |
| `user_id` | `BIGINT` | NULL, FK $\rightarrow$ `users.id` | Người thực hiện hành động (Actor) |
| `action` | `VARCHAR(100)` | NOT NULL | Mã hành động (`CREATE_EXAM`, `SUBMIT_REVIEW`, `APPROVE_EXAM`, `REJECT_EXAM`, `RELEASE_EXAM`, `REVOKE_EXAM`, `INTEGRITY_MISMATCH`, `MAKER_CHECKER_VIOLATION`, `UNAUTHORIZED_ACCESS`, `SESSION_DISPLACED`, `DEVICE_MISMATCH_DETECTED`, `MFA_ENABLED`, `MFA_VERIFY_FAILED`, `PROCTOR_ALERT_SENT`, ...) |
| `resource_type` | `VARCHAR(50)` | NULL | Loại tài nguyên (`exam`, `exam_release`, `permission`, `auth`, `user`...) |
| `resource_id` | `BIGINT` | NULL | ID tài nguyên bị tác động |
| `result` | `ENUM` | NOT NULL | Kết quả kiểm soát (`allow` / `deny`) |
| `reason` | `TEXT` | NULL | Lý do chi tiết (tự động che giấu `Bearer`, `password`, `secret`, `ENC:...`) |
| `meta` | `TEXT` | NULL | Metadata bổ sung (đã qua masking) |
| `created_at` | `DATETIME` | NOT NULL | Thời điểm ghi vết (chặn mọi `@PreUpdate` / `@PreRemove`) |

#### 6.3. Bảng `activity_logs`
Lưu lịch sử hoạt động chung của người dùng (`id`, `user_id`, `action`, `details`, `created_at`).

---

## 4. TÀI KHOẢN PHÂN QUYỀN CSDL (MYSQL PoLP) & REDIS KEYSPACES

| Tầng lưu trữ | Tài khoản / Keyspace | Phạm vi & Mục đích |
| :--- | :--- | :--- |
| **MySQL 8.0** | `exam_app` | Tài khoản Backend Spring Boot: chỉ cấp DML (`SELECT, INSERT, UPDATE, DELETE, EXECUTE`; không có `DROP` trên Production). |
| **MySQL 8.0** | `exam_report` | Chỉ đọc (`SELECT`) phục vụ tra cứu/báo cáo. |
| **MySQL 8.0** | `exam_deploy` | Tài khoản quản trị DDL/Migration dùng riêng cho CI/CD. |
| **Redis 7** | `exam:ratelimit:auth:{ip}` | Bộ đếm giới hạn tần suất request đăng nhập/refresh/MFA (TTL 60s). |
| **Redis 7** | `exam:denylist:jwt:{jti}` | Danh sách thu hồi tức thì Access Token khi Logout, khóa tài khoản, Reuse Detection hoặc Single Session (TTL = thời gian sống còn lại của JWT). |
| **Redis 7** | `exam:session:active:{username}` | Lưu `jti` phiên hiện hành phục vụ Single Active Session cho `STUDENT` (TTL = `jwt.expiration-ms`). |
| **Redis 7** | `exam:denylist:jwt:mfa:otp:{user}:{step}` | Chống tái sử dụng mã TOTP 6 số trong cùng cửa sổ 30 giây (TTL 90s). |
