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
   - Khi chạy bằng file `.jar` đóng gói, bạn có thể đặt một file `db.properties` cùng thư mục với file `.jar` — `DatabaseManager` sẽ ưu tiên đọc file bên ngoài trước để không cần build lại dự án.

---

## BƯỚC 3: BIÊN DỊCH VÀ CHẠY KIỂM THỬ (BUILD & TEST)

Hệ thống được trang bị bộ Unit Test chuẩn chỉ để đảm bảo logic mạng và mã hóa không có sai sót. Hãy chạy test trước khi khởi động ứng dụng.

1. Mở Terminal / PowerShell / Command Prompt.
2. Di chuyển (`cd`) vào thư mục gốc của dự án (thư mục chứa file `pom.xml` ngoài cùng):
   ```bash
   cd C:\Users\duyho\Downloads\CaesarChatTransfer_Project
   ```
3. Chạy lệnh sau để tải thư viện (`Gson`, `SLF4J`, `FlatLaf`, `MySQL Connector`, `JUnit 5`, `H2`) và thực thi toàn bộ **120 Unit & Integration Tests** (`common`: 36, `client`: 13, `server`: 71):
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

### 4.1. Khởi động Server (Bắt buộc chạy trước)
1. **Cách 1 (Từ IDE):** Mở dự án bằng IntelliJ IDEA, Eclipse hoặc VS Code, tìm class **`com.tcpchat.server.ServerMain`** trong phân hệ `server` và bấm **Run**.
2. **Cách 2 (Từ Terminal với Fat JAR):**
   ```bash
   java -jar server/target/server-1.0.0-SNAPSHOT.jar
   # Hoặc chỉ định cổng tùy chọn (mặc định 9999):
   java -jar server/target/server-1.0.0-SNAPSHOT.jar 8888
   ```
3. Theo dõi Console. Nếu Server khởi động thành công, bạn sẽ thấy các dòng log:
   ```text
   Khởi động Caesar Chat Server...
   Đang khởi tạo Database Connection Pool (size=5) tới URL: ...
   Đã khởi tạo xong Connection Pool với 5 kết nối sẵn sàng.
   ```

### 4.2. Khởi động Client
1. **Cách 1 (Từ IDE):** Tìm class **`com.tcpchat.client.ClientMain`** trong phân hệ `client` và bấm **Run**.
2. **Cách 2 (Từ Terminal với Fat JAR):**
   ```bash
   java -jar client/target/client-1.0.0-SNAPSHOT.jar
   ```
3. Hộp thoại **Connect to Server** (`LoginDialog`) sẽ hiện ra yêu cầu nhập:
   - **Server IP:** Mặc định điền sẵn IP Cloud VPS (`103.20.102.126`). Nếu bạn chạy Server trên cùng máy tính cá nhân, hãy đổi thành `127.0.0.1`.
   - **Port:** `9999` (Port mặc định của Server).
4. Bấm **Connect**.

*Mẹo: Bạn có thể chạy file `ClientMain` nhiều lần để tạo ra nhiều Client độc lập kết nối cùng lúc tới Server!*

---

## BƯỚC 5: HƯỚNG DẪN SỬ DỤNG (USER GUIDE)

1. **Nhắn tin bảo mật (Caesar Cipher):**
   - Ở cửa sổ Chat (`Caesar Chat Client`), nhìn góc dưới bên trái có ô **Caesar Key (1-25)** (mặc định là `7`). Bạn có thể giữ nguyên hoặc nhập một số nguyên từ `1` đến `25`.
   - Nhập đoạn văn bản cần gửi vào ô nhập liệu bên cạnh (Ví dụ: `HELLO WORLD`).
   - Bấm nút **Send Text** (hoặc nhấn `Enter`).
   - Client sẽ tự động gửi `KEY_EXCHANGE`, mã hóa văn bản theo khóa đã chọn và gửi bản mã lên Server. Server giải mã, lưu MySQL, đếm tần suất chữ cái và trả `TEXT_RESULT` về. Bảng tần suất ký tự bên phải sẽ tự động cập nhật theo thời gian thực.

2. **Truyền File nhị phân (Chunked Streaming 8KB):**
   - Bấm nút **Send File**.
   - Chọn một tệp tin bất kỳ (ảnh, PDF, tài liệu, video...; hệ thống hỗ trợ tối đa **500 MB** theo `ServerConfig.MAX_FILE_SIZE`).
   - Thanh tiến trình (`JProgressBar`) phía dưới cùng sẽ xuất hiện và cập nhật từ `0%` đến `100%` trên luồng nền `SwingWorker`, giữ cho giao diện Chat luôn mượt mà.
   - Khi hoàn tất, hệ thống hiển thị thông báo đã nhận file và lưu tại thư mục `uploads/` trên Server.
   
3. **Kiểm tra dữ liệu (Database Check):**
   - Mở lại MySQL Workbench và truy vấn:
     `SELECT * FROM messages;`
     `SELECT * FROM file_transfers;`
   - Bạn sẽ thấy toàn bộ lịch sử các giao dịch vừa rồi đã được lưu vết lại chính xác từng thời điểm!
   - Thư mục `uploads/` sẽ được tự động tạo ra trong thư mục chứa mã nguồn Server, chứa bản sao của các file bạn vừa tải lên.
