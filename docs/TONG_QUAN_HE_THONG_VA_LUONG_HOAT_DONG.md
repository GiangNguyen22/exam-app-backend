# TÀI LIỆU TỔNG QUAN HỆ THỐNG, PHÂN QUYỀN, USE CASE & LUỒNG HOẠT ĐỘNG

> **Dự án**: Ứng dụng Phê duyệt, Phát hành & Thi Trắc nghiệm An toàn (`ExamApplication` & `exam-app-backend`)  
> **Phiên bản tài liệu**: `v2.1` (Cập nhật đầy đủ sau khi hoàn thành Phase 1 $\rightarrow$ Phase 7: MFA 2FA, Redis Phân tán, Single Active Session, Device Binding & Lock Task Mode)  
> **Ngăn xếp công nghệ**: Android (Kotlin, Jetpack Compose, Material 3, OkHttp/Retrofit, Android Keystore) + Spring Boot 2.7.14 (Java 11, Spring Security, JWT, AOP, JPA, WebSocket STOMP) + MySQL 8.0 + Redis 7 + Docker.  
> **Tài liệu CSDL & ERD chi tiết**: Xem [CO_SO_DU_LIEU_VA_MO_HINH_ERD.md](./CO_SO_DU_LIEU_VA_MO_HINH_ERD.md).

---

## 1. TỔNG QUAN HỆ THỐNG & KIẾN TRÚC

Hệ thống giải quyết bài toán tổ chức thi trắc nghiệm nội bộ với yêu cầu bảo mật chặt chẽ suốt vòng đời đề thi: từ lúc giáo viên soạn đề, gửi thẩm định độc lập (**Maker-Checker**), mã hóa dữ liệu trong CSDL (**AES-256-GCM**), bảo vệ tính toàn vẹn bằng chữ ký mật mã (**HMAC-SHA256**), phát hành có kiểm soát theo lớp và khung giờ (**ExamRelease**), cho đến khi thí sinh làm bài trên thiết bị Android dưới cơ chế chống gian lận chủ động và giám sát thời gian thực (**WebSocket STOMP**).

```mermaid
flowchart LR
    Android["Android App (Compose + Keystore + Anti-Cheat)"]
    REST["Spring Boot REST API (JWT + RateLimit + AOP RBAC)"]
    WS["WebSocket / STOMP (/ws-proctoring)"]
    Crypto["Crypto & Integrity Layer (AES-256-GCM + HMAC-SHA256)"]
    DB[("MySQL 8.0 (PoLP: exam_app / exam_report / exam_deploy)")]
    Audit[("Immutable Audit Logs")]

    Android -->|"HTTPS + Bearer JWT"| REST
    Android <-->|"WSS + STOMP + JWT"| WS
    REST --> Crypto
    Crypto --> DB
    REST --> Audit
    WS --> DB
```

---

## 2. MÔ HÌNH PHÂN QUYỀN ĐANG ÁP DỤNG

Hệ thống **không chỉ dùng RBAC thuần túy**, mà áp dụng **Mô hình Phân quyền Đa tầng (Hybrid Access Control)** kết hợp 4 cơ chế bổ trợ lẫn nhau:

1. **RBAC theo Permission chi tiết (`User` $\rightarrow$ `Role` $\rightarrow$ `Permission`)**:
   - Quyền được chuẩn hóa theo định dạng `resource:action` (ví dụ: `exam:approve`, `exam:release`, `question:create`) trong `PermissionConstants.java`.
   - Thực thi qua **Custom AOP Annotations** (`@RequirePermission`, `@RequireAnyPermission`) kết hợp `PermissionAspect` và `PermissionEvaluatorService`. Mọi hành vi thiếu quyền đều bị chặn (`403 Forbidden`) và tự động ghi vết `AuditResult.deny` vào bảng `audit_logs`.
2. **Kiểm soát Quyền sở hữu Tài nguyên (Ownership / Resource-Level ABAC-lite)**:
   - Chống lỗ hổng **IDOR**: Ở tầng Service (`ExamService`, `ExamReleaseService`, `ProctoringEventService`), giáo viên chỉ được sửa, xóa, phát hành, thu hồi hoặc xem log giám sát của **chính đề thi mình tạo** (`exam.createdBy == currentUser.id`), trừ vai trò `ADMIN` (hoặc `APPROVER` đối với quyền xem rà soát).
   - Học sinh chỉ được truy cập đề thi khi thuộc đúng nhóm lớp (`student_group_members`) và nằm trong khung giờ của `ExamRelease` đang mở.
3. **Phân tách Trách nhiệm — Separation of Duties (Maker-Checker)**:
   - Ràng buộc cứng ở cả tầng Service (`ExamApprovalService.verifyMakerChecker`) và tầng CSDL (`CHECK (approver_id <> creator_id)` trên bảng `exam_approvals`): **Người tạo đề tuyệt đối không thể tự phê duyệt hoặc từ chối đề của chính mình**, ngay cả khi có nhiều role.
4. **Phân quyền CSDL theo Đặc quyền Tối thiểu (Database PoLP)**:
   - Tách tài khoản MySQL: `exam_app` (ứng dụng chạy nghiệp vụ, không có `DROP`), `exam_report` (`SELECT` chỉ đọc), `exam_deploy` (migration DDL/CI-CD), không sử dụng `root` cho ứng dụng.

---

## 3. DANH SÁCH ACTOR, VAI TRÒ & MA TRẬN 23 PERMISSIONS

Hệ thống có **4 Actor chính** (được khởi tạo tại `DataInitializer.java`):

| Actor / Role | Mô tả vai trò nghiệp vụ | Phạm vi trách nhiệm chính |
| :--- | :--- | :--- |
| **`ADMIN`** | Quản trị viên hệ thống | Quản lý người dùng, khóa/mở tài khoản, cấu hình động Role & Permission (RBAC), quản lý môn học/chủ đề/lớp học, tra cứu toàn bộ Audit Log và giám sát hệ thống. |
| **`TEACHER`** *(Maker)* | Giáo viên ra đề & giám thị | Quản lý ngân hàng câu hỏi (tạo/sửa/xóa/import Excel), tạo/sinh đề thi, gửi đề đi duyệt, phát hành đề đã duyệt theo lớp & khung giờ, thu hồi khẩn cấp, giám sát phòng thi realtime, gửi cảnh báo và xem điểm. |
| **`APPROVER`** *(Checker)* | Người thẩm định / Phê duyệt đề | Tiếp nhận danh sách đề chờ duyệt (`SUBMITTED`), chuyển trạng thái rà soát (`IN_REVIEW`), kiểm tra nội dung & chữ ký toàn vẹn, Phê duyệt (`APPROVED`), Yêu cầu chỉnh sửa (`CHANGES_REQUESTED`) hoặc Từ chối (`REJECTED`). Không tự tạo/phát hành đề. |
| **`STUDENT`** | Thí sinh / Học sinh | Xem danh sách ca thi được phát hành cho lớp mình, vào làm bài trong khung giờ hợp lệ (dưới cơ chế chống gian lận), nhận cảnh báo từ giám thị, nộp bài (có hỗ trợ lưu tạm mã hóa offline) và xem điểm của chính mình. |

### Ma trận phân bổ 23 Permissions (`PermissionConstants.java`)

| Nhóm chức năng | Mã Permission | `ADMIN` | `TEACHER` | `APPROVER` | `STUDENT` |
| :--- | :--- | :---: | :---: | :---: | :---: |
| **Ngân hàng câu hỏi** | `question:create`, `question:update`, `question:delete`, `question:import` | ✅ | ✅ | ❌ | ❌ |
| **Xem câu hỏi** | `question:view` | ✅ | ✅ | ✅ | ❌ |
| **Quản trị User** | `user:view`, `user:create`, `user:update`, `user:lock` | ✅ | ❌ | ❌ | ❌ |
| **Quản trị RBAC & Audit** | `rbac:manage`, `audit:view` | ✅ | ❌ | ❌ | ❌ |
| **Soạn & Gửi duyệt đề** | `exam:create`, `exam:delete`, `exam:generate`, `exam:submitReview` | ✅ | ✅ | ❌ | ❌ |
| **Thẩm định & Duyệt đề** | `exam:review`, `exam:approve`, `exam:reject` | ✅ *(tuân thủ Maker-Checker)* | ❌ | ✅ | ❌ |
| **Phát hành & Thu hồi** | `exam:release`, `exam:revoke` | ✅ | ✅ *(chỉ đề của mình)* | ❌ | ❌ |
| **Kết quả & Báo cáo** | `exam:viewResults` | ✅ | ✅ | ❌ | ❌ |
| **Thi & Xem điểm cá nhân** | `exam:submit`, `exam:viewOwnResults` | ✅ | ❌ | ❌ | ✅ |

---

## 4. DANH MỤC USE CASE THEO ACTOR

### 4.1. Nhóm Chung (Tất cả Actor)
- **UC-01**: Đăng nhập bằng tài khoản/mật khẩu (có Rate Limit theo IP & khóa brute-force 15 phút nếu sai 5 lần).
- **UC-02**: Tự động làm mới phiên đăng nhập ngầm qua Refresh Token Rotation (RTR) khi Access Token (15 phút) hết hạn.
- **UC-03**: Đăng xuất an toàn (thu hồi Refresh Token trên Server + xóa sạch token, bộ đệm bài làm và log giám sát trên Android).
- **UC-04**: Xem thông tin hồ sơ cá nhân (`/api/users/me`).

### 4.2. Actor: `ADMIN`
- **UC-05**: Tạo, cập nhật, khóa/mở khóa tài khoản người dùng; tự sinh mã sinh viên / mã giảng viên.
- **UC-06**: Gán vai trò (`ADMIN`, `TEACHER`, `APPROVER`, `STUDENT`) cho người dùng và cấu hình động Permission cho từng Role (`/api/rbac/**`).
- **UC-07**: Quản lý danh mục Môn học (`Subject`), Chủ đề (`Topic`) và Nhóm/Lớp học sinh (`StudentGroup`).
- **UC-08**: Tra cứu, lọc và xuất file **Excel (`.xlsx`) / PDF** Nhật ký kiểm toán bất biến (`/api/audit-logs`, `/api/audit-logs/export/excel|pdf`).

### 4.3. Actor: `TEACHER`
- **UC-09**: Tạo, sửa, xóa câu hỏi; đính kèm hình ảnh an toàn (kiểm tra Magic Bytes, đổi tên UUID); Import hàng loạt từ file Excel.
- **UC-10**: Tạo đề thi thủ công hoặc tự động sinh đề theo ma trận độ khó (`EASY`/`MEDIUM`/`HARD`).
- **UC-11**: Gửi đề thi đang ở trạng thái `DRAFT` sang thẩm định (`SUBMITTED`); theo dõi lịch sử phiên bản (`ExamVersion`).
- **UC-12**: Phát hành đề thi đã `APPROVED` cho 1 hoặc nhiều lớp kèm khung giờ mở/đóng (`ExamRelease`).
- **UC-13**: Thu hồi khẩn cấp 1 ca thi hoặc toàn bộ đề thi kèm lý do bắt buộc (`REVOKED`).
- **UC-14**: Giám sát phòng thi realtime qua WebSocket STOMP (xem `cheatRiskScore`, danh sách vi phạm) và gửi cảnh báo trực tiếp tới thí sinh.
- **UC-15**: Xem kết quả, thống kê điểm thi, **xuất báo cáo PDF / Excel (`.xlsx`)** theo từng đề thi (`/api/results/exams/{id}/report/export/excel|pdf`, có Anti-IDOR) và sử dụng giải thích đáp án AI (Gemini).

### 4.4. Actor: `APPROVER`
- **UC-16**: Xem danh sách các đề thi đang chờ duyệt (`SUBMITTED`, `IN_REVIEW`).
- **UC-17**: Nhận thẩm định (`start-review`), kiểm tra chi tiết toàn bộ câu hỏi, đáp án đúng, lịch sử duyệt và kiểm tra chữ ký toàn vẹn HMAC.
- **UC-18**: Phê duyệt đề thi (`APPROVED` — tự động ký HMAC-SHA256 `integrityTag`).
- **UC-19**: Yêu cầu chỉnh sửa (`CHANGES_REQUESTED` — bắt buộc nhận xét $\ge 10$ ký tự, tự động sinh phiên bản `v+1` ở trạng thái `DRAFT`).
- **UC-20**: Từ chối đề thi (`REJECTED` — bắt buộc nhận xét $\ge 10$ ký tự).

### 4.5. Actor: `STUDENT`
- **UC-21**: Xem danh sách các ca thi đang mở và sắp diễn ra dành cho lớp của mình.
- **UC-22**: Vào làm bài thi trong khung giờ hợp lệ (nhận gói câu hỏi đã ẩn đáp án đúng/giải thích, tự động bật lớp bảo vệ chống gian lận).
- **UC-23**: Lưu tạm bài làm mã hóa AES-256-GCM trên thiết bị; tự động thử gửi lại (`PendingSubmission`) nếu rớt mạng khi nộp bài.
- **UC-24**: Nhận cảnh báo trực tiếp từ giám thị qua WebSocket STOMP ngay trên màn hình làm bài.
- **UC-25**: Nộp bài thi, tự động chấm điểm và xem kết quả của chính mình (chỉ hiện đáp án chi tiết nếu giáo viên bật `showAnswersAfterSubmit`).

---

## 5. LUỒNG HOẠT ĐỘNG CHI TIẾT CỦA TỪNG CHỨC NĂNG

### 5.1. Luồng Xác thực & Refresh Token Rotation (RTR)

```mermaid
sequenceDiagram
    participant App as Android Client
    participant Filter as RateLimiter & JwtFilter
    participant Auth as AuthService & RefreshTokenService
    participant DB as MySQL (users, refresh_tokens)

    App->>Filter: POST /api/auth/login (username, password)
    Filter->>Auth: Kiểm tra giới hạn IP (20 req/phút)
    Auth->>DB: Kiểm tra locked_until & đối chiếu BCrypt
    alt Sai mật khẩu >= 5 lần
        Auth->>DB: Khóa tài khoản 15 phút
        Auth-->>App: 401 LockedException
    else Hợp lệ
        Auth->>DB: Lưu SHA-256(refreshToken) hạn 7 ngày
        Auth-->>App: 200 OK (AccessToken 15p + RefreshToken 7 ngày)
        App->>App: Mã hóa lưu vào Android Keystore (AES-256-GCM)
    end

    Note over App,Auth: Khi AccessToken hết hạn (401)
    App->>Auth: OkHttp TokenAuthenticator (synchronized) -> POST /api/auth/refresh
    Auth->>DB: Tìm hash RefreshToken
    alt Token đã từng bị thu hồi / thay thế (Reuse Detection)
        Auth->>DB: Thu hồi TOÀN BỘ token của User + Ghi AuditLog cảnh báo
        Auth-->>App: 401 Unauthorized (Buộc đăng nhập lại)
    else Hợp lệ
        Auth->>DB: Đánh dấu token cũ replaced + cấp cặp token mới
        Auth-->>App: 200 OK (AccessToken mới + RefreshToken mới)
    end
```

### 5.2. Vòng đời Đề thi, Phiên bản & Phê duyệt Maker-Checker + HMAC

```mermaid
stateDiagram-v2
    [*] --> DRAFT: Teacher tạo đề (v1)
    DRAFT --> SUBMITTED: Teacher gửi duyệt (khóa sửa nội dung)
    SUBMITTED --> IN_REVIEW: Approver nhận thẩm định
    SUBMITTED --> APPROVED: Approver duyệt trực tiếp
    IN_REVIEW --> APPROVED: Approver phê duyệt (Ký HMAC-SHA256)
    IN_REVIEW --> CHANGES_REQUESTED: Approver yêu cầu sửa (comment >= 10 ký tự)
    SUBMITTED --> CHANGES_REQUESTED: Approver yêu cầu sửa
    CHANGES_REQUESTED --> DRAFT: Hệ thống tự tạo phiên bản mới (v+1)
    IN_REVIEW --> REJECTED: Approver từ chối (comment >= 10 ký tự)
    SUBMITTED --> REJECTED: Approver từ chối
    APPROVED --> SCHEDULED: Teacher hẹn lịch phát hành cho lớp
    APPROVED --> RELEASED: Teacher phát hành ngay (Verify HMAC)
    SCHEDULED --> RELEASED: Đến startTime (Auto-sync)
    RELEASED --> CLOSED: Hết endTime
    SCHEDULED --> REVOKED: Thu hồi khẩn cấp
    RELEASED --> REVOKED: Thu hồi khẩn cấp (Hủy bài đang DOING)
```

**Quy tắc cốt lõi trong luồng duyệt & toàn vẹn**:
- Khi Teacher bấm **Gửi duyệt**, `ExamVersion` chuyển sang `SUBMITTED` và **khóa toàn bộ thao tác sửa/xóa đề và câu hỏi** (`checkExamModifiable`).
- Khi Approver bấm **Phê duyệt**:
  1. Kiểm tra `exam.createdBy != approver.id` (**Maker-Checker**). Nếu vi phạm $\rightarrow$ ném `MakerCheckerViolationException` (`403`) + ghi AuditLog.
  2. `ExamIntegrityService` gom toàn bộ câu hỏi (sắp xếp theo `orderIndex`) và đáp án (sắp xếp theo `id`), xuất **Canonical JSON** rồi tính **HMAC-SHA256** bằng khóa `INTEGRITY_SECRET_KEY`, lưu vào `exam_versions.integrity_tag`.
  3. Mọi câu hỏi/đáp án khi ghi xuống MySQL đều đi qua `AesGcmAttributeConverter` (mã hóa **AES-256-GCM** với IV 12-byte ngẫu nhiên, tiền tố `ENC:`).

### 5.3. Luồng Phát hành (`ExamRelease`) & Thu hồi Khẩn cấp (`REVOKED`)

1. **Phát hành (`POST /api/releases/exams/{examId}`)**:
   - Kiểm tra quyền `exam:release` + quyền sở hữu đề (`verifyExamOwnership`).
   - Xác minh phiên bản đang ở trạng thái `APPROVED` (hoặc `SCHEDULED`/`RELEASED` khi mở thêm cho lớp khác; chặn tuyệt đối `DRAFT`/`REJECTED`/`REVOKED`).
   - **Bắt buộc xác minh lại HMAC-SHA256** (`verifyExamVersion`). Nếu dữ liệu trong DB từng bị sửa lén dù chỉ 1 ký tự $\rightarrow$ chặn ngay với `409 Conflict` (`ExamIntegrityCompromisedException`) + báo động AuditLog `INTEGRITY_MISMATCH`.
   - Tạo bản ghi `ExamRelease` gắn `exam_version_id`, `student_group_id`, `start_time`, `end_time`.
2. **Thu hồi khẩn cấp (`POST /api/releases/{releaseId}/revoke` hoặc `/api/exams/{examId}/revoke`)**:
   - Yêu cầu quyền `exam:revoke` và lý do thu hồi tối thiểu 5 ký tự.
   - Đổi trạng thái `ExamRelease` $\rightarrow$ `REVOKED`, lập tức chuyển các phiên `ExamResult` đang `DOING` của nhóm bị ảnh hưởng sang `CANCELLED`.
   - Mọi request lấy câu hỏi hoặc nộp bài tiếp theo của học sinh bị chặn ngay với `409 Conflict`.

### 5.4. Luồng Làm bài thi An toàn & Chống gian lận (Android Client)

1. **Kiểm soát đầu vào**: Học sinh mở đề (`GET /api/exams/{id}/questions`) $\rightarrow$ Backend đối chiếu `ExamRelease` (đúng lớp, `startTime <= now <= endTime`, chưa `REVOKED`) + kiểm tra lại HMAC-SHA256 + loại bỏ trường `correct` và `explanation` trước khi trả về.
2. **Phòng tuyến trên thiết bị Android (`ExamTakingScreen`)**:
   - Bật `FLAG_SECURE` chặn chụp/quay màn hình.
   - Đăng ký `Activity.ScreenCaptureCallback` (Android 14+ / API 34) qua `ScreenCaptureManager` để ghi nhận `SCREENSHOT_ATTEMPT`.
   - Bọc nội dung câu hỏi/đáp án trong `DisableSelection` chống copy; tự động xóa Clipboard (`clearPrimaryClip`) khi vào/rời/resume/nộp bài.
   - Theo dõi rời ứng dụng (`AppLifecycleMonitor`: `APP_BACKGROUND` / `APP_FOREGROUND`), chia đôi màn hình (`SPLIT_SCREEN_DETECTED`), và rớt mạng (`NetworkMonitor`: `CONNECTION_LOST` / `CONNECTION_RESTORED`).
   - Giám sát tiếp tục duy trì cả khi thí sinh chuyển sang màn xác nhận nộp bài (`SubmitConfirmationScreen`), chỉ dừng khi nộp bài thành công hoặc thoát hẳn.
3. **Bộ đệm Offline mã hóa**:
   - Đáp án đang chọn và hàng đợi nộp bài (`PendingSubmission`) trong `ExamAttemptStore`, cùng hàng đợi sự kiện vi phạm trong `ProctoringEventBuffer` đều được mã hóa **AES-256-GCM** qua `KeystoreCryptoManager` (có AAD tách biệt từng domain).
   - `ProctoringEventBuffer` dùng `Mutex` đồng bộ, chỉ xóa batch sự kiện sau khi gửi thành công lên server. Khi nộp bài thành công hoặc đăng xuất, toàn bộ bộ đệm tạm được xóa sạch.

### 5.5. Luồng Giám sát Realtime (WebSocket STOMP & Cảnh báo Trực tiếp)

```mermaid
sequenceDiagram
    participant Student as Android (Thí sinh)
    participant API as ProctoringEventService
    participant Broker as WebSocket STOMP (/ws-proctoring)
    participant Teacher as Android (Giáo viên)

    Teacher->>Broker: CONNECT (JWT) + SUBSCRIBE /topic/exam/{examId}/monitor
    Student->>Broker: CONNECT (JWT) + SUBSCRIBE /queue/student/{studentId}/alerts
    Note over Broker: Kiểm tra JWT & RBAC/Ownership trên SUBSCRIBE

    Student->>API: POST /api/exams/{examId}/proctoring-events (vd: SCREENSHOT_ATTEMPT)
    API->>API: Validate eventType + Tính cheatRiskScore (0-100) & riskLevel
    API->>Broker: Broadcast tới /topic/exam/{examId}/monitor
    Broker-->>Teacher: Cập nhật Realtime Risk Score & Badge cảnh báo

    Teacher->>API: POST /api/exams/{examId}/proctoring-events/students/{studentId}/alert
    API->>Broker: Push tới /queue/student/{studentId}/alerts + Ghi AuditLog
    Broker-->>Student: Hiện Popup cảnh báo đè lên màn hình thi
```

---

## 6. SO SÁNH TÍNH NĂNG & BẢO MẬT: TRƯỚC (PROJECT CŨ) VS HIỆN TẠI (SAU PHASE 1–7)

| Hạng mục | Project cũ (Trước đây) | Hệ thống hiện tại (Sau Phase 1–7) |
| :--- | :--- | :--- |
| **Vai trò & Quy trình đề thi** | 3 vai trò (`ADMIN`, `TEACHER`, `STUDENT`). Giáo viên tạo đề xong học sinh thấy ngay, không có duyệt hay phiên bản. | **4 vai trò** (thêm `APPROVER`), quản lý phiên bản (`ExamVersion`), khóa sửa khi gửi duyệt, quy trình **Maker-Checker** bắt buộc ở cả Service & DB (`CHECK constraint`). |
| **Phân phối & Thu hồi đề** | Gắn trực tiếp `startTime`/`endTime` trên `Exam`, không thu hồi được giữa giờ. | Quản lý phát hành `ExamRelease` theo từng lớp/khung giờ, đồng bộ trạng thái tự động và **Thu hồi khẩn cấp (`REVOKED`)** hủy ngay lượt `DOING`. |
| **Bảo vệ dữ liệu đề thi (At-Rest & Integrity)** | Câu hỏi & đáp án lưu **plaintext** trong MySQL; không phát hiện được sửa lén DB. | Mã hóa trường dữ liệu **AES-256-GCM** (`AesGcmAttributeConverter`) + chữ ký toàn vẹn **Canonical JSON & HMAC-SHA256** kiểm tra trước khi phát hành và cấp đề. |
| **Xác thực & Phiên đăng nhập** | 1 Access Token sống lâu (1 giờ), không thu hồi được, không chống brute-force; Client lưu JWT bản rõ + `allowBackup=true`. | **Redis Rate Limit** theo IP + **khóa 15 phút** khi sai 5 lần; **Access Token 15p (kèm `jti`) + Refresh Token Rotation 7 ngày** (hash SHA-256 + **Reuse Detection**) + **Redis Denylist** thu hồi tức thì; **Single Active Session (`STUDENT`)**; **MFA TOTP 2FA** cho `ADMIN`/`APPROVER` (đăng nhập & ký duyệt đề); Android lưu bằng **Keystore AES-256-GCM** + `allowBackup=false`. |
| **Phân quyền & Chống IDOR** | Dùng `@PreAuthorize` SpEL dài dòng; thiếu check chủ sở hữu đề & thiếu RBAC ở endpoint đọc log giám sát. | Chuẩn hóa **AOP `@RequirePermission`**, kiểm tra sở hữu chống IDOR trên `Exam`, `ExamRelease`, `ProctoringEvent`; tự động ghi `AuditLog` khi từ chối. |
| **Bảo mật Upload & Mạng** | `/uploads/**` mở tự do không cần auth; Android bật `usesCleartextTraffic=true` & hardcode IP. | `/uploads/**` yêu cầu JWT, kiểm tra **Magic Bytes** (PNG/JPEG), đổi tên UUID, `X-Content-Type-Options: nosniff`; Android có `network_security_config.xml` và `BuildConfig.API_BASE_URL`. |
| **Chống gian lận & Giám sát** | Chỉ poll REST 3 giây/lần, sự kiện lệch chuẩn, lưu tạm không mã hóa; 2 máy có thể dùng chung tài khoản thi hộ. | Chuẩn hóa `SecurityEventType` 2 đầu; `FLAG_SECURE` + `ScreenCaptureCallback` (API 34+) + chặn copy + xóa Clipboard + Split-Screen + **Lock Task / Kiosk Mode** + **Device Binding (`X-Device-Id`)** khóa 1 phiên thi = 1 thiết bị; bộ đệm offline mã hóa AES-256-GCM; **WebSocket STOMP realtime** tính `cheatRiskScore` & gửi cảnh báo trực tiếp. |
| **Cơ sở dữ liệu & Secret** | Backend kết nối MySQL bằng `root`; hardcode mật khẩu & key trong YAML/Docker. | **MySQL PoLP** (`exam_app` không có `DROP`, tách `exam_report`, `exam_deploy`); cách ly toàn bộ secret vào `.env`; có `application-prod.yaml` & `ProdSecurityEnvironmentValidator` **fail-fast** ở Production. |
| **Audit Log & Kiểm thử** | Audit Log đơn giản; ít test bảo mật. | `AuditLog` bất biến (`@Immutable`, `INSERT ONLY`, tự masking token/secret); **70 integration/security tests** (Backend) + **18 unit tests** (Android) vượt qua 100%. |

---

## 7. ĐỀ XUẤT CÁC CƠ CHẾ BẢO MẬT CÓ THỂ PHÁT TRIỂN THÊM (HƯỚNG MỞ RỘNG)

Hệ thống hiện tại đã đáp ứng rất đầy đủ cho đồ án và môi trường trường học/nội bộ. Nếu định hướng nâng cấp lên **môi trường Production quy mô lớn hoặc kỳ thi chứng chỉ quan trọng**, có thể cân nhắc bổ sung các cơ chế sau theo mức ưu tiên:

### Ưu tiên Cao (Nên triển khai nếu lên Production quy mô lớn)
1. **TLS/HTTPS + Certificate Pinning trên Android**:
   - Hiện `network_security_config.xml` đã chặn cleartext ở bản release; khi có domain HTTPS thật nên cấu hình **Certificate Pinning** (`<pin-set>`) để chống tấn công nghe lén MITM (như Charles/Burp Proxy có cài CA giả trên thiết bị).
2. **Kiểm tra toàn vẹn Thiết bị (Play Integrity API & Root / Emulator / Frida Detection)**:
   - Phát hiện thiết bị đã Root, bật USB Debugging, chạy trên máy giả lập hoặc bị hook bởi Frida/Xposed (để vô hiệu hóa `FLAG_SECURE`), từ đó chặn vào phòng thi hoặc gắn cờ rủi ro cao.
*(Lưu ý: **MFA / TOTP 2FA cho `ADMIN` & `APPROVER`**, **Redis Rate Limit / Denylist / Single Active Session**, và **Android Lock Task Mode & Device Binding** đã được triển khai hoàn thiện trong **Phase 7**.)*

### Ưu tiên Trung bình (Nâng cao tính chống chối bỏ & quản trị khóa)
3. **Quản lý Khóa tập trung (KMS / HashiCorp Vault) & Cơ chế Key Rotation**:
   - Hỗ trợ xoay vòng định kỳ `EXAM_ENCRYPTION_KEY` và `INTEGRITY_SECRET_KEY` theo `keyId` mà không làm gián đoạn việc giải mã câu hỏi cũ.
4. **Chữ ký số Bất đối xứng (Ed25519 / RSA) cho Phê duyệt Đề thi**:
   - Thay vì chỉ dùng khóa đối xứng HMAC-SHA256 chung của server, mỗi `APPROVER` có thể ký duyệt bằng khóa bí mật riêng để đạt tính **Chống chối bỏ (Non-repudiation)** ở mức cao nhất.
5. **Hash-Chained Audit Log (Chuỗi băm liên kết kiểu Blockchain nhẹ)**:
   - Mỗi bản ghi `audit_logs` lưu thêm `prev_hash` và `row_hash = SHA-256(prev_hash + payload)` để phát hiện ngay lập tức nếu DBA có quyền cao nhất cố tình xóa hoặc sửa bản ghi trực tiếp trong MySQL.

---

## 8. PHÂN TÍCH LỰA CHỌN GIẢI PHÁP & SO SÁNH PHƯƠNG ÁN CHO TỪNG CƠ CHẾ BẢO MẬT

Mục này giải thích rõ **tại sao hệ thống chọn từng giải pháp bảo mật** và **đối chiếu ưu/nhược điểm với các phương án thay thế**, phục vụ trực tiếp cho bảo vệ đồ án và kiến trúc kỹ thuật.

### 8.1. Băm mật khẩu người dùng: **BCrypt (Đang sử dụng)**
- **Tại sao chọn BCrypt ở giai đoạn hiện tại**: Tích hợp sẵn trong Spring Security (`BCryptPasswordEncoder`), không cần thêm thư viện ngoài (`bcprov`), tự động sinh salt ngẫu nhiên cho từng mật khẩu, tiêu tốn rất ít RAM (tránh rủi ro OOM khi nhiều học sinh đăng nhập đồng thời trên server cấu hình vừa) và đủ an toàn cho quy mô hệ thống thi nội bộ. *(Trong tương lai nếu nâng cấp lên môi trường Production quy mô lớn, có thể chuyển sang **Argon2id** kèm Lazy Migration).*

| Phương án | Ưu điểm | Nhược điểm | Phù hợp với dự án? |
| :--- | :--- | :--- | :---: |
| **BCrypt (Đang dùng)** | Ổn định, tích hợp sẵn Spring Security, nhẹ RAM khi login đồng thời, đủ an toàn cho hệ thống vừa/nhỏ. | Chỉ dùng ~4 KB RAM (yếu hơn Argon2id trước GPU/FPGA chuyên dụng), cắt cụt mật khẩu dài > 72 byte. | **Đang áp dụng** |
| **Argon2id (Hướng nâng cấp)** | Chống GPU/ASIC mạnh nhất (memory-hard), chống side-channel, không giới hạn 72 byte, chuẩn OWASP mới nhất. | Tốn RAM khi nhiều user đăng nhập đồng thời; cần thêm thư viện BouncyCastle trên Spring Boot 2.7. | Mở rộng tương lai |
| **PBKDF2-HMAC-SHA256** | Chuẩn NIST/FIPS, có sẵn trong JDK không cần thư viện ngoài. | Không memory-hard $\rightarrow$ rất dễ bị bẻ khóa nhanh bằng GPU/ASIC chuyên dụng. | Kém hơn Argon2id |
| **Scrypt** | Memory-hard, chống GPU/ASIC tốt. | Kém tối ưu hơn Argon2id về cân bằng chống side-channel và khó cấu hình tham số hơn. | Thay thế được nhưng Argon2id ưu việt hơn |
| **SHA-256 / MD5 thuần** | Rất nhanh. | **Không an toàn** để lưu mật khẩu (dễ bị brute-force hàng tỷ lần/giây bằng GPU). | **Loại bỏ** |

### 8.2. Mã hóa Dữ liệu Đề thi trong CSDL: **AES-256-GCM (JPA Field-Level Encryption)**
- **Tại sao chọn AES-256-GCM ở tầng ứng dụng**: Bảo vệ nội dung câu hỏi/đáp án ngay cả khi kẻ tấn công dump được file backup SQL hoặc DBA dùng `SELECT` trực tiếp trong MySQL. Mode **GCM** (Authenticated Encryption — AEAD) cung cấp đồng thời **Tính bí mật** + **Xác thực chống sửa ciphertext**, mỗi bản ghi sinh IV 96-bit ngẫu nhiên nên cùng 1 câu hỏi cho ra 2 bản mã khác nhau. Chỉ mã hóa cột nội dung nhạy cảm để các cột metadata (môn học, độ khó) vẫn lọc/index được bình thường.

| Phương án | Ưu điểm | Nhược điểm |
| :--- | :--- | :--- |
| **AES-256-GCM Field-Level (Đã chọn)** | Chặn đọc trộm kể cả khi có quyền `SELECT` DB hoặc lộ file dump; chống sửa đổi bản mã; hiệu năng cao nhờ AES-NI. | Không thể `LIKE '%keyword%'` trực tiếp trên cột đã mã hóa trong SQL. |
| **AES-CBC + HMAC riêng** | Phổ biến, an toàn nếu triển khai đúng Encrypt-then-MAC. | Dễ lỗi triển khai (padding oracle, quên xác thực MAC), chậm và phức tạp hơn GCM. |
| **MySQL TDE (Transparent Data Encryption)** | Trong suốt hoàn toàn, vẫn `LIKE`/index được mọi cột. | Chỉ chống trộm ổ đĩa vật lý; ai có tài khoản DB chạy `SELECT` hoặc dump SQL vẫn đọc được bản rõ 100%. |
| **Mã hóa bất đối xứng (RSA)** | Tách khóa công khai/bí mật. | Rất chậm, giới hạn kích thước dữ liệu theo độ dài khóa, không phù hợp mã hóa trực tiếp nội dung câu hỏi dài. |

### 8.3. Kiểm tra Toàn vẹn Đề thi: **Canonical JSON + HMAC-SHA256**
- **Tại sao chọn Canonical JSON + HMAC-SHA256**: Nhanh, chuẩn hóa deterministic (sắp xếp câu hỏi theo `orderIndex`, đáp án theo `id`) nên không bị sai lệch do thứ tự `Set` trong Java; dùng khóa bí mật `INTEGRITY_SECRET_KEY` tách biệt ngoài DB giúp phát hiện ngay mọi hành vi sửa lén nội dung câu hỏi trong DB trước khi phát hành và trước khi cấp đề cho thí sinh.

| Phương án | Ưu điểm | Nhược điểm |
| :--- | :--- | :--- |
| **Canonical JSON + HMAC-SHA256 (Đã chọn)** | Rất nhanh, đơn giản, chống giả mạo nếu kẻ tấn công không có `INTEGRITY_SECRET_KEY` ngoài DB. | Khóa đối xứng dùng chung trên server $\rightarrow$ không cung cấp tính chống chối bỏ cá nhân ở mức chữ ký từng Approver. |
| **SHA-256 thuần (không có secret key)** | Tính toán đơn giản nhất. | Kẻ có quyền ghi DB có thể sửa câu hỏi rồi tự tính lại SHA-256 ghi đè `integrity_tag`. |
| **Chữ ký số Bất đối xứng (Ed25519 / RSA)** | Chống chối bỏ tuyệt đối (mỗi Approver ký bằng private key riêng). | Phức tạp về quản lý hạ tầng PKI / chứng thư số / mất khóa cá nhân của người duyệt. |

### 8.4. Quản lý Phiên & Token: **Access Token (15p) + Refresh Token Rotation (7 ngày) + Redis Denylist**
- **Tại sao chọn phương án này**: Giảm thiểu tối đa cửa sổ rủi ro nếu lộ Access Token (chỉ sống 15 phút), vẫn giữ trải nghiệm mượt trên mobile nhờ `OkHttp TokenAuthenticator` tự làm mới ngầm. Lưu SHA-256 của Refresh Token và áp dụng **Reuse Detection** giúp phát hiện ngay nếu Refresh Token bị đánh cắp. Kết hợp **Redis Denylist (`TASK-T15`)** giải quyết triệt để điểm yếu cố hữu của JWT là "không thu hồi tức thì được khi Logout hoặc bị khóa tài khoản".

| Phương án | Ưu điểm | Nhược điểm |
| :--- | :--- | :--- |
| **Short JWT + RTR + Redis Denylist (Đã triển khai)** | Cân bằng tối ưu giữa hiệu năng mobile, bảo mật chống trộm token (Reuse Detection), thu hồi tức thì và Single Active Session. | Phức tạp hơn JWT đơn, cần quản lý bảng `refresh_tokens` và Redis. |
| **JWT đơn sống lâu (1–24 giờ)** | Đơn giản nhất, hoàn toàn stateless. | Không thể thu hồi khi Logout/lộ token/khóa tài khoản cho đến khi hết hạn. |
| **Session/Cookie truyền thống** | Thu hồi phiên tức thì dễ dàng trên server. | Kém tự nhiên với Mobile App (Retrofit/WebSocket Bearer), khó mở rộng đa nền tảng và cần dính cấu hình CSRF/sticky session. |

### 8.5. Mô hình Phân quyền: **Hybrid RBAC (AOP `@RequirePermission`) + Ownership + Maker-Checker**
- **Tại sao chọn Hybrid**: RBAC thuần theo Role quá cứng và dễ lộ lỗ hổng **IDOR** (giáo viên B sửa đề giáo viên A) hoặc **lạm quyền nội bộ** (người tạo đề tự duyệt đề). Kết hợp Permission chi tiết (`resource:action`) qua AOP + kiểm tra chủ sở hữu (`createdBy`) + Maker-Checker ở cả Service và DB (`CHECK constraint`) tạo phòng thủ chiều sâu (Defense in Depth).

| Phương án | Ưu điểm | Nhược điểm |
| :--- | :--- | :--- |
| **Hybrid RBAC + Ownership + Maker-Checker (Đã chọn)** | Ngăn IDOR, ngăn tự duyệt đề, quản trị quyền linh hoạt theo `Permission` trên UI Admin, code sạch với AOP. | Cần viết guard ownership cẩn thận ở từng Service nghiệp vụ. |
| **Role-only (`hasRole("TEACHER")`)** | Viết rất nhanh. | Không gán quyền chi tiết động được, dễ dính IDOR và không tách biệt được Maker/Checker. |
| **ABAC thuần (Policy Engine như OPA)** | Cực kỳ linh hoạt theo mọi thuộc tính ngữ cảnh. | Quá nặng và phức tạp so với quy mô hệ thống thi trường học. |

### 8.6. Lưu trữ Dữ liệu Nhạy cảm trên Android: **Android Keystore (AES-256-GCM + AAD)**
- **Tại sao chọn trực tiếp Android Keystore**: `androidx.security:security-crypto` (`EncryptedSharedPreferences`) đã bị Google **deprecated**. Tự quản lý khóa 256-bit trong **AndroidKeyStore** (hardware-backed TEE/StrongBox trên thiết bị mới) kết hợp `AES/GCM/NoPadding` + **AAD** (phân tách domain token / bài làm / log giám sát) đảm bảo khóa không bao giờ rời khỏi vùng an toàn, không phụ thuộc thư viện lỗi thời và chạy ổn định tới Android 15 (SDK 35).

| Phương án | Ưu điểm | Nhược điểm |
| :--- | :--- | :--- |
| **Android Keystore AES-256-GCM + AAD (Đã chọn)** | Chuẩn hiện đại, không deprecated, khóa lưu trong phần cứng TEE/StrongBox, chống hoán đổi ciphertext giữa các mục nhờ AAD. | Cần viết cẩn thận phần quản lý IV ngẫu nhiên và xử lý lỗi Keystore. |
| **EncryptedSharedPreferences (Jetpack Security)** | Dễ tích hợp nhanh. | Đã bị Google **deprecated**, ít cập nhật vá lỗi. |
| **SharedPreferences / Room bản rõ** | Đơn giản nhất. | Máy bị root hoặc backup ADB đọc lộ ngay toàn bộ JWT và nội dung bài thi. |

### 8.7. Xác thực Đa yếu tố cho `ADMIN` & `APPROVER`: **TOTP 2FA (Google Authenticator)** *(Phase 7 - TASK-T14)*
- **Tại sao chọn TOTP (RFC 6238)**: Miễn phí vận hành (không tốn phí SMS Gateway), hoạt động **offline hoàn toàn** trên điện thoại người quản trị/duyệt đề, chống tấn công SIM-swapping hơn hẳn SMS OTP, và triển khai chuẩn quốc tế.

| Phương án | Ưu điểm | Nhược điểm |
| :--- | :--- | :--- |
| **TOTP 2FA (Đã triển khai)** | Miễn phí, chạy offline, chống SIM-swap, chuẩn bảo mật doanh nghiệp. | Người dùng cần cài app Authenticator (Google/Microsoft Authenticator); cần cơ chế khôi phục khi mất máy. |
| **SMS OTP** | Quen thuộc với mọi người dùng. | Tốn phí gửi tin nhắn, phụ thuộc sóng nhà mạng, dễ bị tấn công SIM-swapping/chặn SMS. |
| **Email OTP** | Dễ tích hợp qua SMTP. | Kém an toàn nếu email dùng chung mật khẩu hoặc bị chiếm quyền; hay bị trễ/rơi vào thư mục Spam. |
| **Passkey / WebAuthn (FIDO2)** | Chống phishing tuyệt đối. | Yêu cầu hạ tầng cấu hình RP/domain HTTPS chuẩn và phức tạp hơn trên mobile nội bộ. |

### 8.8. Chống Gian lận & Giám sát: **WebSocket STOMP + `FLAG_SECURE` + `ScreenCaptureCallback` + Device Binding & Lock Task Mode**
- **Tại sao chọn tổ hợp này**: Đạt độ trễ giám sát dưới 1 giây (WebSocket STOMP) thay vì spam request HTTP Polling, đồng thời tôn trọng quyền riêng tư & hiệu năng thiết bị tầm trung (không cần stream video camera nặng băng thông). Bổ sung **Device Binding (`X-Device-Id`) + Lock Task Mode (`TASK-T16`)** khóa chặt kịch bản 2 máy dùng chung 1 tài khoản làm hộ bài.

| Phương án | Ưu điểm | Nhược điểm |
| :--- | :--- | :--- |
| **WebSocket STOMP + OS Anti-Cheat + Device Binding (Đã chọn & mở rộng)** | Realtime < 1 giây, nhẹ băng thông/pin, chặn chụp màn hình, copy, thoát app, chia đôi màn hình và làm hộ bài trên máy thứ 2. | Chưa phát hiện được hành vi dùng **điện thoại thứ 2 bên ngoài** chụp màn hình máy đang thi. |
| **HTTP Polling định kỳ** | Đơn giản, dễ cài đặt. | Trễ 3–10 giây, tốn tài nguyên server khi 100+ thí sinh thi cùng lúc, không đẩy cảnh báo tức thì được. |
| **AI Camera / Audio Proctoring** | Phát hiện được người thi hộ hoặc nhìn tài liệu bên ngoài. | Tốn chi phí GPU/băng thông cực lớn, nóng máy/hao pin điện thoại, nhiều vấn đề pháp lý về quyền riêng tư. |

### 8.9. Rate Limiting & Chống Brute-Force: **Redis Distributed Rate Limit + Account Lockout** *(Phase 7 - TASK-T15)*
- **Tại sao chọn Redis kết hợp Account Lockout**: Tách biệt bảo vệ theo **IP** (chống spam/DoS endpoint login) và theo **tài khoản** (khóa tạm 15 phút khi sai 5 lần, không khóa vĩnh viễn để tránh bị lợi dụng DoS tài khoản người khác). Dùng Redis giúp giảm tải ghi MySQL khi bị tấn công, giữ trạng thái qua lần restart, và đồng bộ tức thì nếu sau này mở rộng nhiều node Backend.

| Phương án | Ưu điểm | Nhược điểm |
| :--- | :--- | :--- |
| **Redis Rate Limit + Account Lockout (Đã triển khai)** | Nhanh (RAM), giảm tải MySQL, bền vững khi restart, sẵn sàng scale ngang, dùng chung hạ tầng với Token Denylist. | Thêm 1 container `redis:7-alpine` (~15–20MB RAM) trong Docker Compose. |
| **In-memory JVM (Fallback test/local)** | Không cần dịch vụ ngoài. | Mất sạch bộ đếm khi restart Backend, không đồng bộ được khi chạy > 1 instance. |
| **Chỉ dùng CAPTCHA** | Chặn bot tự động tốt. | Gây phiền trải nghiệm trên Mobile App, không ngăn được tấn công thử mật khẩu thủ công và phụ thuộc dịch vụ bên thứ 3 (Google/Cloudflare). |
