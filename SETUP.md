# HƯỚNG DẪN CÀI ĐẶT VÀ VẬN HÀNH DỰ ÁN CAESARCHATTRANSFER
Tài liệu này cung cấp các bước chi tiết từ A-Z để bạn có thể biên dịch, kiểm thử (chạy Unit Test) và vận hành ứng dụng Client-Server này trên máy tính của bạn.

---

## BƯỚC 1: CHUẨN BỊ MÔI TRƯỜNG (PREREQUISITES)

Trước khi bắt đầu, hãy đảm bảo máy tính của bạn đã được cài đặt các phần mềm sau:
1. **Java Development Kit (JDK) 17 trở lên**: Bạn có thể tải từ Oracle hoặc Eclipse Temurin. Đảm bảo biến môi trường `JAVA_HOME` trỏ tới JDK 17+ (nếu máy cài nhiều phiên bản Java, hãy trỏ `JAVA_HOME` đúng về JDK 17 để Maven biên dịch ổn định).
2. **Apache Maven (3.9.x trở lên)**: Dùng để tải thư viện và build project (lệnh `mvn -version` trên terminal phải chạy thành công).
3. **MySQL Server (8.x)**: Hệ quản trị cơ sở dữ liệu để lưu trữ tin nhắn, tần suất ký tự và nhật ký truyền file. Cần có công cụ như MySQL Workbench, DBeaver hoặc MySQL CLI để quản lý.

---

## BƯỚC 2: THIẾT LẬP CƠ SỞ DỮ LIỆU (DATABASE SETUP)

Hệ thống bắt buộc phải có Database để lưu trữ dữ liệu.
1. Mở MySQL Workbench (hoặc công cụ tương đương) và kết nối vào MySQL Server của bạn.
2. Chạy câu lệnh tạo Database:
   ```sql
   CREATE DATABASE IF NOT EXISTS caesar_chat_db;
   USE caesar_chat_db;
   ```
3. Khởi tạo cấu trúc bảng: 
   Mở file `schema.sql` nằm ở đường dẫn `server/src/main/resources/schema.sql` và chạy toàn bộ mã SQL trong đó. Quá trình này sẽ tạo ra 4 bảng: `clients`, `messages`, `char_frequencies`, và `file_transfers`.
4. Cấu hình thông tin đăng nhập:
   Mở file `server/src/main/resources/db.properties`.
   Sửa lại `db.username` và `db.password` cho trùng khớp với tài khoản MySQL trên máy bạn (có thể giữ nguyên `db.pool.size=5`).
   *Lưu ý:*
   - Không thay đổi tham số `db.url` trừ khi MySQL của bạn chạy ở một port khác ngoài `3306` hoặc khác host.
   - `DatabaseManager` tự động nạp cấu hình theo thứ tự ưu tiên: `-Ddb.config` / biến môi trường `DB_CONFIG_PATH` → `./db.properties` (thư mục chạy) → tệp `db.properties` nằm **cùng thư mục với file `.jar`** → classpath `db.properties`, đồng thời hỗ trợ ghi đè qua biến môi trường (`DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `DB_DRIVER`, `DB_POOL_SIZE`) mà không cần đóng gói lại JAR.
   - Connection Pool khởi tạo dung lượng động theo `db.pool.size`, áp dụng giới hạn chờ mượn kết nối `10 giây` (`poll`) và tự kiểm tra/tạo mới kết nối nếu MySQL ngắt kết nối ngầm.

---

## BƯỚC 3: BIÊN DỊCH VÀ CHẠY KIỂM THỬ (BUILD & TEST)

Hệ thống được trang bị bộ Unit Test chuẩn chỉ để đảm bảo logic mạng và mã hóa không có sai sót. Hãy chạy test trước khi khởi động ứng dụng.

1. Mở Terminal / PowerShell / Command Prompt.
2. Di chuyển (`cd`) vào thư mục gốc của dự án (thư mục chứa file `pom.xml` ngoài cùng):
   ```bash
   cd C:\Users\duyho\Downloads\CaesarChatTransfer_Project
   ```
3. Chạy lệnh sau để tải thư viện (`Gson`, `SLF4J`, `FlatLaf`, `MySQL Connector`, `JUnit 5`, `H2`) và thực thi toàn bộ **123 Unit & Integration Tests** (`common`: 37, `client`: 13, `server`: 73 — bao gồm `BroadcastIntegrationTest` kiểm thử Broadcast hai chiều + lưu DB):
   ```bash
   mvn clean test
   ```
   **Dấu hiệu thành công:** Terminal in ra `BUILD SUCCESS` với `Tests run` toàn bộ đạt `0 failures, 0 errors, 0 skipped`.

4. (Tùy chọn) Đóng gói dự án thành 2 file Fat JAR độc lập (chứa sẵn toàn bộ thư viện phụ thuộc):
   ```bash
   mvn clean package -DskipTests
   ```
   Sản phẩm sau khi build nằm tại:
   - Server JAR: `server/target/server-1.0.0-SNAPSHOT.jar`
   - Client JAR: `client/target/client-1.0.0-SNAPSHOT.jar`

---

## BƯỚC 4: CHẠY HỆ THỐNG THỰC TẾ

### 4.1. Khởi động Server (Bắt buộc chạy trước nếu dùng Localhost / LAN)
*(Nếu bạn chỉ muốn kết nối tới **CloudVPS `103.20.102.126:9999`** — nơi dịch vụ `systemd caesarchat.service` tại `/opt/caesarchat/` đang chạy sẵn 24/7 — bạn có thể bỏ qua bước này và chuyển thẳng sang mục **4.2**).*

1. **Cách 1 (Từ IDE):** Mở dự án bằng IntelliJ IDEA, Eclipse hoặc VS Code, tìm class **`com.tcpchat.server.ServerMain`** trong phân hệ `server` và bấm **Run**.
2. **Cách 2 (Từ Terminal với Fat JAR):**
   ```bash
   java -jar server/target/server-1.0.0-SNAPSHOT.jar
   # Hoặc chỉ định cổng tùy chọn (mặc định 9999):
   java -jar server/target/server-1.0.0-SNAPSHOT.jar 8888
   ```
3. Theo dõi Console (toàn bộ log phía Server dùng tiếng Anh thuần ASCII để hiển thị sạch trên mọi Terminal Windows/Linux). Nếu khởi động thành công, bạn sẽ thấy:
   ```text
   Starting Caesar Chat Server...
   Loaded database configuration from classpath db.properties
   Initializing Database Connection Pool (size=5) to URL: jdbc:mysql://localhost:3306/caesar_chat_db?...
   Connection Pool initialized with 5 ready connections.
   TCP Server listening on port: 9999
   ```

### 4.2. Khởi động Client (Trên 1 máy hoặc nhiều máy tính khác nhau)
1. **Cách 1 (Từ IDE):** Tìm class **`com.tcpchat.client.ClientMain`** trong phân hệ `client` và bấm **Run**.
2. **Cách 2 (Từ Terminal với Fat JAR):**
   ```bash
   java -jar client/target/client-1.0.0-SNAPSHOT.jar
   ```
   *Khi chạy trên máy tính khác:* Chỉ cần máy đó cài **Java 17 trở lên** và chép duy nhất tệp `client/target/client-1.0.0-SNAPSHOT.jar` (không cần cài Maven, MySQL hay tải mã nguồn nếu kết nối CloudVPS).
3. Hộp thoại **Connect to Server** (`LoginDialog`) sẽ hiện ra yêu cầu nhập:
   - **Server IP:** Mặc định điền sẵn IP Cloud VPS **`103.20.102.126`**. Nếu chạy Server cục bộ trên cùng máy, đổi thành **`127.0.0.1`**; nếu chạy trong cùng Wi-Fi/LAN, mở Inbound Firewall TCP `9999` trên máy Server và nhập IPv4 LAN của máy Server.
   - **Port:** **`9999`** (tất cả Client đều nhập cùng cổng đích `9999`; hệ điều hành sẽ tự cấp cổng nguồn tạm thời khác nhau cho từng Client).
4. Bấm **Connect**.

*Mẹo: Mở 2 hoặc nhiều cửa sổ Client cùng kết nối tới cùng một Server (`103.20.102.126:9999` hoặc `127.0.0.1:9999`) để kiểm thử nhắn tin Broadcast hai chiều theo thời gian thực!*

---

## BƯỚC 5: HƯỚNG DẪN SỬ DỤNG (USER GUIDE)

1. **Nhắn tin bảo mật & Broadcast hai chiều (Caesar Cipher):**
   - Ở cửa sổ Chat (`Caesar Chat Client`), nhìn góc dưới bên trái có ô **Caesar Key (1-25)** (mặc định là `7`). Bạn có thể giữ nguyên hoặc nhập một số nguyên từ `1` đến `25`.
   - Nhập đoạn văn bản cần gửi vào ô nhập liệu bên cạnh (Ví dụ: `Hello Caesar 2026! Xin chào`).
   - Bấm nút **Send Text** (hoặc nhấn `Enter`).
   - Client gửi `KEY_EXCHANGE`, mã hóa văn bản gốc (**Plain**) thành bản mã (**Cipher**) theo khóa đã chọn và gửi lên Server.
   - Server giải mã, lưu MySQL (giao dịch ACID cho `messages` và `char_frequencies`), đếm tần suất ký tự, sau đó:
     * Trả kết quả về **chính người gửi** (`broadcast=false`, hiển thị màu xanh lá **`Server (Plain)`**).
     * **Phát tán (Broadcast)** tới **mọi Client khác đang kết nối** (`broadcast=true`, hiển thị màu tím kèm định danh **`<IP:Port> (Cipher [K=...])`** và **`<IP:Port> (Plain)`**).
   - Bảng tần suất ký tự (`Frequency Analysis`) bên phải của các Client sẽ tự động cập nhật theo thời gian thực.

2. **Truyền File nhị phân (Chunked Streaming 8KB):**
   - Bấm nút **Send File**.
   - Chọn một tệp tin bất kỳ (ảnh, PDF, tài liệu, tệp nhị phân...; hệ thống hỗ trợ tối đa **500 MB** theo `ServerConfig.MAX_FILE_SIZE`).
   - Thanh tiến trình (`JProgressBar`) phía dưới cùng sẽ cập nhật từ `0%` đến `100%` trên luồng nền `SwingWorker`, giữ giao diện mượt mà. Trong lúc đang gửi file, hệ thống chủ động tạm hoãn `TEXT`/`PONG` (`isSendingFile`/`isReceivingFile`) để bảo toàn tuyệt đối luồng byte nhị phân.
   - Khi hoàn tất, Server gửi `FILE_ACK` (đồng bộ qua `synchronized sendMessage`) và lưu tệp tại thư mục `uploads/` trên Server (có thể đối chiếu toàn vẹn bằng `Get-FileHash -Algorithm SHA256` trên Windows và `sha256sum` trên VPS).
   
3. **Kiểm tra dữ liệu & Tài liệu sơ đồ CSDL (Database Check):**
   - Mở MySQL Workbench (hoặc MySQL CLI trên CloudVPS) và truy vấn 4 bảng trong `caesar_chat_db`:
     ```sql
     SELECT * FROM clients ORDER BY client_id DESC LIMIT 10;
     SELECT * FROM messages ORDER BY id DESC LIMIT 10;
     SELECT * FROM char_frequencies ORDER BY id DESC LIMIT 20;
     SELECT * FROM file_transfers ORDER BY id DESC LIMIT 10;
     ```
   - Thư mục `uploads/` sẽ được tự động tạo trong thư mục chạy Server, chứa bản sao các tệp đã tải lên.
   - Bộ sơ đồ thiết kế cơ sở dữ liệu và tầng `db` được xuất riêng tại `docs/diagrams/db/` (`caesar-chat-db.dbml`, 8 tệp `.mmd`, thư mục ảnh `png/` và `svg/`).
