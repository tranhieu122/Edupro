# HƯỚNG DẪN VÀ ĐỀ XUẤT CÔNG CỤ AUTOMATION TEST CHO DỰ ÁN EDUREPO

> **Dự án:** EduRepo - Hệ thống Quản lý và Lưu trữ Học liệu Trực tuyến
> **Công nghệ lõi:** Java 25, Spring Boot 4.1.2, Spring Security 7, Thymeleaf, MySQL 8, Flyway và Server-Sent Events (SSE).
> **Tài liệu tham khảo:** [docs/Ke-hoach-kiem-thu-EduRepo.docx](file:///c:/Users/thesh/BLTcongngheJAVA/EduRepo/docs/Ke-hoach-kiem-thu-EduRepo.docx).

---

## 1. ĐẶC THÙ HỆ THỐNG VÀ BÀI TOÁN KIỂM THỬ CỦA EDUREPO

Hệ thống **EduRepo** không chỉ là một ứng dụng Web CRUD thông thường mà sở hữu nhiều cơ chế kỹ thuật phức tạp:
1. **Kiến trúc Server-Side Rendering (Thymeleaf) kết hợp AJAX/SSE Client:** Giao diện rendered từ server với trung tâm thông báo thời gian thực và upload/preview ảnh đại diện.
2. **Luồng dữ liệu thời gian thực (SSE):** Các kênh thông báo đẩy trực tiếp thay đổi trạng thái mà không cần tải lại trang.
3. **Quy trình nghiệp vụ tài liệu đa tầng:** Tải lên tệp PDF/DOC/DOCX tới 200MB -> Phê duyệt Rubric nhiều tiêu chí -> Cấp quyền Submitter -> Xuất bản công khai -> Xem và tải về bảo mật.
4. **Bảo mật và Kiểm toán (OWASP Security):** Chống brute-force OTP, chống Path Traversal khi upload, Rate Limiting phân cấp, phân quyền 5 vai trò (Guest, User, Submitter, Reviewer, Admin), Audit Log truy vết.

Để đảm bảo hệ thống vận hành bền bỉ và đạt điểm tối đa khi báo cáo bài tập lớn / đồ án tốt nghiệp, chiến lược kiểm thử tự động cần được xây dựng theo mô hình **Kim tự tháp kiểm thử (Test Pyramid)**.

---

## 2. MÔ HÌNH KIM TỰ THÁP KIỂM THỬ CHO EDUREPO

```
                     / \
                    /   \
                   / E2E \           <-- Playwright / Selenium (UI, Cross-browser)
                  /-------\
                 /  API &  \         <-- REST Assured, Testcontainers MySQL
                / Perf/Sec  \        <-- k6 (Load test), OWASP ZAP (Security)
               /-------------\
              /  Integration  \      <-- Spring Boot Test, MockMvc, @DataJpaTest
             /-----------------\
            /     Unit Test     \    <-- JUnit 5, Mockito, AssertJ (Fast, Isolated)
           /---------------------\
```

---

## 3. CÁC CÔNG CỤ AUTOMATION TEST PHÙ HỢP NHẤT CHO EDUREPO

### 3.1. Tầng Unit Test & Mocking (Đang có sẵn và tối ưu)

| Thành phần | Công nghệ đề xuất | Trạng thái hiện tại | Đánh giá & Ứng dụng |
| :--- | :--- | :---: | :--- |
| **Test Runner** | **JUnit 5 (Jupiter)** | Đã tích hợp | Chuẩn công nghiệp cho Java hiện đại, hỗ trợ `@ParameterizedTest`, dynamic test, lifecycle hooks. |
| **Mocking Framework** | **Mockito 5** | Đã tích hợp | Giả lập các service ngoài như JavaMailSender và File System để test logic cô lập. |
| **Fluent Assertions** | **AssertJ** | Đã tích hợp | Cung cấp cú pháp assertion tự nhiên (`assertThat(result).isNotNull().hasSize(3)`), thông báo lỗi rõ ràng. |

### 3.2. Tầng Integration & Database Test (Tích hợp dịch vụ)

#### A. Spring Boot Test + MockMvc (Mock Controller)
- **Ưu điểm:** Khởi động Web Application Context mà không cần bật server HTTP thật; chạy siêu nhanh; kiểm tra phân quyền Spring Security (`@WithMockUser`), CSRF token, validation annotations `@Valid`.
- **Ứng dụng trong EduRepo:** Đã triển khai rất tốt trong [BackendRegressionTest.java](file:///c:/Users/thesh/BLTcongngheJAVA/EduRepo/src/test/java/com/hieu/edurepo/controller/BackendRegressionTest.java) và [AuditFixRegressionTest.java](file:///c:/Users/thesh/BLTcongngheJAVA/EduRepo/src/test/java/com/hieu/edurepo/controller/AuditFixRegressionTest.java).

#### B. Testcontainers (Chạy MySQL thật trong Docker Container)
- **Vấn đề giải quyết:** Hiện tại test dùng database H2 in-memory. H2 có cú pháp SQL và dialect khác MySQL 8 (đặc biệt là Fulltext search, các hàm JSON, Flyway migration script V1-V8).
- **Giải pháp:** Sử dụng thư viện `testcontainers-mysql` (đã có trong `pom.xml`).
- **Ưu điểm:** Tự động kéo container Docker MySQL 8 lên khi chạy test và tự dọn dẹp khi test xong. Đảm bảo 100% môi trường test đồng nhất với Production.

```java
@Testcontainers
@SpringBootTest
class MysqlRealIntegrationTest {

    @Container
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("edurepo_test")
            .withUsername("test")
            .withPassword("test");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
    }

    @Test
    void shouldRunFlywayMigrationCleanly() {
        // Kiểm tra chạy sạch 8 file Flyway trên MySQL thật
    }
}
```

---

### 3.3. Tầng End-to-End (E2E) & UI Browser Testing: 👑 **MICROSOFT PLAYWRIGHT**

Đối với một website có Server-Side Rendering (Thymeleaf) kết hợp AJAX, Modal Popup, Widget thu nhỏ và **đặc biệt là Server-Sent Events (SSE)** như EduRepo, **Playwright là lựa chọn số 1 vượt trội hoàn toàn so với Selenium hay Cypress**.

#### So sánh Playwright với Selenium & Cypress:

| Tiêu chí | **Microsoft Playwright (Khuyên dùng)** | Selenium WebDriver | Cypress |
| :--- | :--- | :--- | :--- |
| **Ngôn ngữ hỗ trợ** | **Java**, TypeScript, JavaScript, Python | Java, C#, Python... | Chỉ JavaScript / TypeScript |
| **Cơ chế chờ (Auto-wait)** | **Tự động chờ element sẵn sàng**, không bao giờ bị lỗi `ElementNotFound` hay `StaleElement` | Phải viết `Thread.sleep()` hoặc `WebDriverWait` thủ công rườm rà | Tự động chờ |
| **Hỗ trợ SSE & WebSocket** | **Native**, lắng nghe và intercept trực tiếp luồng streaming mạng | Cực kỳ khó bắt gói tin SSE | Hạn chế đa tab / streaming |
| **Kiểm thử đa phiên (Multi-context)** | Tạo 2 browser context độc lập trong 1s (Test Chat giữa Submitter & Reviewer cùng lúc) | Phải bật 2 trình duyệt riêng biệt rất nặng | Không hỗ trợ nhiều trình duyệt cùng lúc |
| **Tốc độ thực thi** | Nhanh hơn 3 - 5 lần nhờ CDP (Chrome DevTools Protocol) | Chậm do qua WebDriver bridge trung gian | Trung bình |
| **Báo cáo (Tracing & Video)** | Tự động quay video, chụp ảnh từng step, ghi lại timeline DOM | Cần cài thêm plugin bên ngoài | Có video |

### 3.4. Tầng API Automation Testing: **REST ASSURED**

Trong khi MockMvc chỉ giả lập nội bộ Spring, **REST Assured** là công cụ kiểm thử black-box gửi request HTTP thật tới máy chủ đang chạy.

- **Thế mạnh:**
  - Kiểm thử upload tệp tin multipart lớn (PDF 50MB - 200MB).
  - Kiểm thử tải tệp tin nhị phân và kiểm tra header `Content-Disposition`.
  - Kiểm thử chuỗi API: `Login -> Lấy Cookie/Session -> Gọi API upload -> Lấy ID -> Gọi API Duyệt`.
  - Cú pháp chuẩn `given() - when() - then()`.

#### Ví dụ kiểm tra API tải tài liệu có token bảo vệ:
```java
@Test
void testSecureDownloadEndpoint() {
    given()
        .cookie("JSESSIONID", authenticatedSessionId)
        .queryParam("token", "valid-one-time-token-123")
    .when()
        .get("/documents/15/download")
    .then()
        .statusCode(200)
        .header("Content-Type", "application/pdf")
        .header("Content-Disposition", containsString("filename="));
}
```

---

### 3.7. Tầng Security & Code Coverage

1. **Báo cáo độ phủ mã nguồn: JaCoCo (Java Code Coverage Library)**
   - Tích hợp trực tiếp vào Maven (`pom.xml`).
   - Tự động xuất báo cáo HTML trực quan đo % độ phủ dòng lệnh (Line Coverage) và rẽ nhánh (Branch Coverage) của toàn bộ 243 test case.
   - Thêm plugin vào `pom.xml`:
   ```xml
   <plugin>
       <groupId>org.jacoco</groupId>
       <artifactId>jacoco-maven-plugin</artifactId>
       <version>0.8.12</version>
       <executions>
           <execution>
               <goals>
                   <goal>prepare-agent</goal>
               </goals>
           </execution>
           <execution>
               <id>report</id>
               <phase>test</phase>
               <goals>
                   <goal>report</goal>
               </goals>
           </execution>
       </executions>
   </plugin>
   ```
   - Chạy lệnh: `mvn clean test jacoco:report` ➔ Báo cáo hiển thị tại `target/site/jacoco/index.html`.

2. **Quét lỗ hổng bảo mật: OWASP Dependency-Check**
   - Quét tự động toàn bộ thư viện bên thứ 3 trong `pom.xml` để phát hiện lỗ hổng CVE đã biết.

---

## 4. BẢNG TỔNG HỢP VÀ ĐỀ XUẤT CÔNG CỤ TỐI ƯU CHO DỰ ÁN

| Phân loại kiểm thử | Công cụ số 1 (Nên dùng ngay) | Công cụ thay thế / Mở rộng | Lý do lựa chọn cho EduRepo |
| :--- | :--- | :--- | :--- |
| **Unit Testing** | **JUnit 5 + Mockito + AssertJ** | Spock Framework | Đang chạy rất tốt 243 test case, chuẩn mực của Java Spring Boot. |
| **Integration Web** | **Spring Boot Test (MockMvc)** | REST Assured | Nhanh, nhẹ, kiểm tra phân quyền Spring Security và CSRF tức thời. |
| **Database Integration** | **Testcontainers (MySQL 8)** | H2 In-Memory DB | Chạy database thật trong Docker, kiểm thử đúng 100% dialect MySQL và Flyway. |
| **E2E & UI Testing** | **Microsoft Playwright (Java)** | Selenium WebDriver | **Tốt nhất cho EduRepo:** Tự động bắt sự kiện SSE, modal, đa tab, quay video lỗi. |
| **Load & Stress Testing** | **k6 (Grafana)** | Apache JMeter | Nhẹ, dễ viết kịch bản tải đồng thời cho tìm kiếm, xem và tải tài liệu. |
| **Code Coverage** | **JaCoCo** | Cobertura | Xuất báo cáo % độ phủ code đẹp mắt, làm minh chứng cho báo cáo đề tài. |

---

## 5. LỘ TRÌNH TRIỂN KHAI KIỂM THỬ TỰ ĐỘNG (ROADMAP)

### Giai đoạn 1: Hoàn thiện nền tảng & Đo lường (Làm ngay)
- [x] Đã có 243 test case Unit & Integration chạy trên JUnit 5.
- [ ] Tích hợp **JaCoCo Maven Plugin** vào `pom.xml` để sinh báo cáo độ phủ mã nguồn (đạt mục tiêu > 80% coverage).
- [ ] Thiết lập **GitHub Actions CI Workflow** chạy tự động `mvn test` mỗi khi push code lên repository.

### Giai đoạn 2: Tự động hóa giao diện người dùng E2E
- [ ] Thêm thư viện **Playwright Java** vào `pom.xml`.
- [ ] Xây dựng 5 kịch bản E2E quan trọng nhất:
  1. *Đăng ký -> Nhận OTP -> Đăng nhập.*
  2. *Submitter nộp bài PDF -> Reviewer duyệt theo Rubric -> Xuất bản.*
  3. *Người dùng gửi đánh giá và báo cáo tài liệu -> Reviewer xử lý báo cáo.*
  4. *Người dùng tìm kiếm tài liệu -> Lọc đa tiêu chí -> Đọc trực tuyến.*
  5. *Đổi mật khẩu -> Đồng bộ SSE đa tab.*

### Giai đoạn 3: Kiểm thử tải
- [ ] Viết kịch bản **k6** kiểm tra 50 người dùng đồng thời tìm kiếm, xem và tải học liệu.

---

## 6. MẪU PIPELINE CI/CD TỰ ĐỘNG HÓA KIỂM THỬ (GITHUB ACTIONS)

Tạo tệp `.github/workflows/test-automation.yml` để hệ thống tự động chạy kiểm thử mỗi khi có commit mới:

```yaml
name: EduRepo Automation Testing Pipeline

on:
  push:
    branches: [ "main", "dev" ]
  pull_request:
    branches: [ "main" ]

jobs:
  test:
    runs-on: ubuntu-latest

    services:
      mysql:
        image: mysql:8.0
        env:
          MYSQL_DATABASE: edurepo_test
          MYSQL_ROOT_PASSWORD: root
        ports:
          - 3306:3306
        options: --health-cmd="mysqladmin ping" --health-interval=10s --health-timeout=5s --health-retries=3

    steps:
    - uses: actions/checkout@v4

    - name: Set up JDK 25
      uses: actions/setup-java@v4
      with:
        java-version: '25'
        distribution: 'temurin'
        cache: maven

    - name: Run Unit & Integration Tests with JaCoCo
      run: mvn clean test jacoco:report

    - name: Upload Test Coverage Report
      uses: actions/upload-artifact@v4
      with:
        name: jacoco-coverage-report
        path: target/site/jacoco/
```

---
*Tài liệu được khởi tạo và cấu trúc chuyên biệt cho đồ án hệ thống EduRepo.*
