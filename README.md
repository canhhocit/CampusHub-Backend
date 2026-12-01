# CampusHub Backend

> Modular Monolith REST API cho nền tảng thương mại điện tử sinh viên P2P tích hợp thanh toán PayOS, ví người bán, định danh eKYC và giao nhận qua Smart Locker.

[![CampusHub Backend CI](https://github.com/canhhocit/CampusHub-Backend/actions/workflows/ci.yml/badge.svg)](https://github.com/canhhocit/CampusHub-Backend/actions/workflows/ci.yml)
[![Java](https://img.shields.io/badge/Java-17-orange.svg)](https://openjdk.java.net/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.4.1-brightgreen.svg)](https://spring.io/projects/spring-boot)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-14+-blue.svg)](https://www.postgresql.org/)
[![Flyway](https://img.shields.io/badge/Flyway-V1--V22-red.svg)](https://flywaydb.org/)

**Hệ sinh thái CampusHub:** [CampusHub-Frontend](https://github.com/canhhocit/CampusHub-Frontend) | **CampusHub-Backend** | [CampusHub-OCR](https://github.com/canhhocit/CampusHub-OCR)

---

## Mục lục

- [Tổng quan kiến trúc](#tổng-quan-kiến-trúc)
- [Nghiệp vụ cốt lõi](#nghiệp-vụ-cốt-lõi)
- [Tech Stack](#tech-stack)
- [Cấu trúc mã nguồn](#cấu-trúc-mã-nguồn)
- [Cài đặt và chạy cục bộ](#cài-đặt-và-chạy-cục-bộ)
- [Biến môi trường](#biến-môi-trường)
- [Bề mặt API chính](#bề-mặt-api-chính)
- [Kiểm thử và CI](#kiểm-thử-và-ci)
- [Triển khai Docker](#triển-khai-docker)
- [Bảo mật và Giới hạn mô phỏng](#bảo-mật-và-giới-hạn-mô-phỏng)

---

## Tổng quan kiến trúc

**CampusHub Backend** được xây dựng theo kiến trúc **Modular Monolith** (Package-by-Feature + Layered Architecture), đóng vai trò trung tâm điều phối xác thực, giao dịch mua/thuê, thanh toán PayOS, giải ngân ví, xử lý khiếu nại và gọi dịch vụ AI `CampusHub-OCR`.

```mermaid
flowchart LR
    FE[CampusHub-Frontend\nReact + Vite PWA] -->|REST / JWT + HttpOnly Cookie| BE[CampusHub-Backend\nSpring Boot 3.4.1]
    BE --> PG[(PostgreSQL + Flyway)]
    BE -->|Optional Cache & Lock| RD[(Redis / In-Memory Fallback)]
    BE -->|X-Internal-Api-Key| OCR[CampusHub-OCR\nFastAPI + PaddleOCR + ONNX]
    BE -->|QR Pay-in & Webhook| PAYOS[PayOS Gateway]
    BE -->|Media Upload| CLD[Cloudinary]
    BE -->|SMTP| MAIL[Mail Server / Mailpit]
```

---

## Nghiệp vụ cốt lõi

1. **Xác thực & Phiên đăng nhập (`auth`, `user`):**
   - Đăng ký tài khoản kèm xác thực email, ràng buộc độ tuổi hợp lệ.
   - JWT Access Token (stateless) kết hợp Refresh Token lưu dạng HttpOnly Cookie, phát hiện tái sử dụng token (token reuse detection) và cơ chế blacklist khi đăng xuất/đổi mật khẩu.
   - Giới hạn tần suất (rate limiting) cho các endpoint nhạy cảm.
2. **Định danh sinh viên eKYC (`identity`, `infrastructure/ocr`):**
   - Quy trình 3 bước khép kín theo phiên (`IdentityVerificationAttempt`): OCR CCCD -> Active Liveness + Passive Anti-Spoofing -> So khớp khuôn mặt 1:1.
   - Fail-closed khi dịch vụ OCR không sẵn sàng hoặc phát hiện giả mạo; chỉ định danh được cấp trên Backend sau khi vượt qua đầy đủ điều kiện.
3. **Marketplace mua bán & cho thuê (`marketplace`, `review`, `upload`):**
   - Tin đăng hỗ trợ bán (`SALE`) và cho thuê theo ngày (`RENTAL`) kèm tiền cọc, đa ảnh/video qua Cloudinary (upload tập trung từ Backend kèm kiểm tra MIME + magic bytes).
   - Tìm kiếm, lọc theo danh mục, khoảng giá, tủ đồ gắn kèm, phân trang và đánh giá sau giao dịch.
4. **Thanh toán PayOS, Ví & Giải ngân (`payment`, `wallet`):**
   - Tạo liên kết/mã QR thanh toán PayOS, xác thực chữ ký Webhook HMAC và đảm bảo idempotency khi xử lý thanh toán đồng thời.
   - Hỗ trợ chế độ `PAYOS_SIMULATION_ENABLED=true` cho môi trường dev/demo cục bộ.
   - Ghi có ví người bán khi hoàn tất giao nhận, hoàn tiền khi hủy/tranh chấp, quản lý tài khoản ngân hàng và yêu cầu rút tiền được Admin phê duyệt.
5. **Giao nhận Smart Locker & Kiosk (`locker`, `order`):**
   - Vòng đời đơn hàng đầy đủ: `PENDING_SELLER` -> `AWAITING_DEPOSIT` -> `READY_FOR_PICKUP` -> `COMPLETED` (hoặc hủy/hoàn trả với đơn thuê).
   - Cấp phát ngăn tủ có khóa đồng thời (optimistic + pessimistic locking), mã PIN 6 chữ số mã hóa (BCrypt + AES-256-GCM), giới hạn số lần nhập sai tại Kiosk và tự động hủy đơn quá hạn.
6. **Khiếu nại, Thông báo & Quản trị (`dispute`, `notification`, `admin`, `audit`):**
   - Tạo tranh chấp gắn theo đơn hàng kèm minh chứng và quy trình phân xử của Admin.
   - Nhật ký kiểm toán (`AuditLog`) cho sự kiện bảo mật, eKYC, thay đổi trạng thái đơn và quyết toán.

---

## Tech Stack

| Thành phần | Công nghệ / Thư viện | Phiên bản / Ghi chú |
|---|---|---|
| Ngôn ngữ & Runtime | Java (Temurin) | `17` |
| Framework | Spring Boot | `3.4.1` (Web, Security, Data JPA, Validation, Mail, Cache) |
| Cơ sở dữ liệu | PostgreSQL + Flyway | PostgreSQL `14+`, Flyway migration `V1` đến `V22` |
| Xác thực | Spring Security + JJWT | `jjwt` `0.12.3` |
| Cache & Phân tán | Caffeine + Spring Data Redis | Bật/tắt Redis qua `REDIS_ENABLED` |
| Thanh toán & Lưu trữ | PayOS Java SDK + Cloudinary | `payos-java` `2.0.1`, `cloudinary-http44` `1.36.0` |
| Tài liệu API | Springdoc OpenAPI | `2.7.0` |
| Kiểm thử | JUnit 5, Spring Test, Mockito, H2 | Profile `test` chạy H2 in-memory chế độ PostgreSQL |

---

## Cấu trúc mã nguồn

```text
CampusHub-Backend/
├── .github/workflows/ci.yml        # GitHub Actions: mvn -B clean test
├── Dockerfile                      # Multi-stage build tối ưu 512MB RAM
├── pom.xml                         # Quản lý dependency Maven
├── .env.example                    # Mẫu biến môi trường chuẩn
└── src/
    ├── main/
    │   ├── java/com/campushub/
    │   │   ├── common/             # bootstrap, config, email, exception, model, security
    │   │   ├── infrastructure/     # idempotency, ocr client, redis
    │   │   └── modules/            # admin, audit, auth, dispute, identity, locker,
    │   │                           # marketplace, notification, order, payment,
    │   │                           # ping, review, upload, user, wallet
    │   └── resources/
    │       ├── application.yml
    │       ├── application-prod.yml
    │       └── db/migration/       # V1__init.sql .. V22__add_coordinates_to_lockers.sql
    └── test/
        ├── java/com/campushub/     # Unit tests & Integration tests (H2)
        └── resources/
            └── application-test.properties
```

---

## Cài đặt và chạy cục bộ

### Yêu cầu tiên quyết

- Java `17+`
- Maven `3.8+`
- PostgreSQL `14+` (hoặc Docker)

### Bước 1: Chuẩn bị PostgreSQL và SMTP test (Mailpit)

```bash
docker run -d --name campushub-db \
  -e POSTGRES_DB=campushub \
  -e POSTGRES_USER=root \
  -e POSTGRES_PASSWORD=rootpassword \
  -p 5432:5432 postgres:14

docker run -d --name campushub-mail \
  -p 1025:1025 -p 8025:8025 axllent/mailpit
```

### Bước 2: Cấu hình môi trường & khởi chạy

```bash
git clone https://github.com/canhhocit/CampusHub-Backend.git
cd CampusHub-Backend
cp .env.example .env
mvn spring-boot:run
```

> Trên PowerShell Windows, nếu cần nạp biến từ `.env` trước khi chạy, hãy cấu hình trực tiếp trong IDE hoặc export các biến trong `.env` vào phiên shell trước lệnh `mvn spring-boot:run`.

- API Base URL mặc định: `http://localhost:8080`
- Swagger UI (môi trường dev): `http://localhost:8080/swagger-ui.html`
- Mailpit UI: `http://localhost:8025`

---

## Biến môi trường

Tham khảo đầy đủ tại [`.env.example`](.env.example). Các nhóm biến chính:

| Nhóm | Biến tiêu biểu | Vai trò |
|---|---|---|
| Database | `DB_URL`, `DB_USER`, `DB_PASSWORD` | Kết nối PostgreSQL |
| Security | `JWT_SECRET`, `PICKUP_ENCRYPTION_KEY`, `CORS_ALLOWED_ORIGINS` | Ký JWT & mã hóa PIN AES-256-GCM (khuyến nghị tối thiểu 32 bytes trên prod) |
| Mail & Admin | `MAIL_HOST`, `MAIL_PORT`, `ADMIN_EMAIL`, `ADMIN_PASSWORD` | Gửi mail xác thực và seed tài khoản Admin |
| Cloudinary | `CLOUDINARY_CLOUD_NAME`, `CLOUDINARY_API_KEY`, `CLOUDINARY_API_SECRET` | Upload ảnh sản phẩm từ Backend |
| PayOS | `PAYOS_CLIENT_ID`, `PAYOS_API_KEY`, `PAYOS_CHECKSUM_KEY`, `PAYOS_SIMULATION_ENABLED` | Thanh toán QR Pay-in & xác thực webhook |
| OCR Service | `OCR_SERVICE_URL`, `OCR_API_KEY`, `OCR_CONNECT_TIMEOUT_MS`, `OCR_READ_TIMEOUT_MS` | Kết nối `CampusHub-OCR` kèm header `X-Internal-Api-Key` |
| Runtime | `SPRING_PROFILES_ACTIVE`, `REDIS_ENABLED`, `PORT` | Chuyển `prod`/`dev`, bật Redis & cổng HTTP |

---

## Bề mặt API chính

| Prefix | Controller | Nhóm chức năng |
|---|---|---|
| `/api/v1/auth` | `AuthController` | Đăng ký, đăng nhập, refresh token, quên/đổi mật khẩu |
| `/api/v1/users` | `UserController` | Hồ sơ cá nhân, đổi thông tin sinh viên |
| `/api/v1/identity/attempts` | `IdentityVerificationController` | Phiên định danh eKYC (OCR -> Liveness -> Face Verify) |
| `/api/v1` | `MarketplaceController` | Sản phẩm, danh mục, lọc tìm kiếm, tin đăng cá nhân |
| `/api/v1/upload` | `UploadController` | Tải ảnh qua Cloudinary có kiểm tra magic bytes |
| `/api/v1/orders` | `OrderController` | Đặt mua/thuê, xác nhận, gửi tủ, nhận hàng, hoàn trả |
| `/api/v1/lockers`, `/api/v1/kiosk` | `LockerController`, `KioskController` | Quản lý tủ đồ & xác thực PIN tại Kiosk |
| `/api/v1` | `PaymentController` | Tạo link/QR PayOS, webhook & kiểm tra trạng thái thanh toán |
| `/api/v1/wallet`, `/api/v1/admin/payouts` | `WalletController`, `AdminPayoutController` | Số dư ví, lịch sử giao dịch, yêu cầu rút tiền & duyệt payout |
| `/api/v1/orders/{orderId}/disputes`, `/api/v1/admin/disputes` | `DisputeController`, `AdminDisputeController` | Khiếu nại đơn hàng & xử lý tranh chấp |
| `/api/v1` | `ReviewController` | Đánh giá giao dịch giữa người mua và người bán |
| `/api/v1/notifications` | `NotificationController` | Thông báo trong hệ thống |
| `/api/v1/admin`, `/api/v1/audit` | `AdminController`, `AuditController` | Dashboard quản trị, cấu hình phí, duyệt eKYC & audit log |

---

## Kiểm thử và CI

Bộ regression mặc định chạy cô lập trên H2 in-memory với profile `test` (không cần PostgreSQL, Redis hay PayOS thật):

```bash
mvn -B clean test
```

Để kiểm chứng tính độc lập thứ tự thực thi (giống môi trường Linux CI):

```bash
mvn -B clean test "-Dsurefire.runOrder=reversealphabetical"
```

Workflow [`.github/workflows/ci.yml`](.github/workflows/ci.yml) chạy bộ regression và một job PostgreSQL 14 riêng trên `ubuntu-latest` (Java 17 Temurin) cho mọi `push` và `pull_request` vào `main`.

Job PostgreSQL chạy `mvn -B -Ppostgres-integration verify`: Flyway áp dụng migration vào database test, Hibernate kiểm tra schema bằng `validate`, sau đó test đọc/ghi và khóa bản ghi qua repository. Job này không thay thế kiểm thử race trên PostgreSQL/Redis.

Để chạy cùng bộ test trên máy phát triển, dùng database dùng riêng cho test, không dùng database ứng dụng:

```powershell
docker run --rm --name campushub-postgres-test -e POSTGRES_DB=campushub_test -e POSTGRES_USER=campushub_test -e POSTGRES_PASSWORD=disposable_test_password -p 55432:5432 postgres:14
```

Trong terminal thứ hai, sau khi PostgreSQL sẵn sàng:

```powershell
$env:CAMPUSHUB_TEST_DB_URL = "jdbc:postgresql://localhost:55432/campushub_test"
$env:CAMPUSHUB_TEST_DB_USER = "campushub_test"
$env:CAMPUSHUB_TEST_DB_PASSWORD = "disposable_test_password"
mvn -B -Ppostgres-integration verify
```

Test từ chối URL ngoài localhost hoặc database không có tên `campushub_test`, và không fallback sang `DB_URL`. Dừng container sau khi test bằng `docker stop campushub-postgres-test`. Migration startup không tự gọi `repair`; lỗi checksum cần được kiểm tra và xử lý bảo trì có chủ đích, không tự sửa lịch sử migration.

---

## Triển khai Docker

`Dockerfile` sử dụng multi-stage build (Maven 3.9.6 + Eclipse Temurin 17 JRE Alpine), chạy dưới non-root user `spring` và cấu hình JVM an toàn cho container 512MB RAM (`-Xms256m -Xmx384m -XX:+UseG1GC`):

```bash
docker build -t campushub-backend .
docker run --env-file .env -p 8080:8080 campushub-backend
```

---

## Bảo mật và Giới hạn mô phỏng

- Không commit `.env` hoặc secret thật lên repository; khi chạy ở môi trường production phải đặt `SPRING_PROFILES_ACTIVE=prod` và tắt các chế độ mô phỏng (`PAYOS_SIMULATION_ENABLED=false`).
- Tầng phần cứng Smart Locker hiện sử dụng **Mock IoT Service** với đầy đủ interface chuyển đổi sang giao thức phần cứng thật (MQTT/REST) ở giai đoạn sau.

---

## Tác giả

- **Dự án:** CampusHub
- **Phát triển:** Phạm Hữu Cảnh
