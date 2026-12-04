# Đọc tài liệu – app Android

App đọc file **PDF**, **Word (.docx, .doc)**, **Excel (.xlsx, .xls, .csv)** và **.txt** trên điện thoại Android 8 trở lên.

- Hiện trong mục **“Mở bằng…”** và **“Chia sẻ”** của Zalo, Tệp, Gmail…
- Đọc được khi **không có mạng**, file không gửi đi đâu.
- PDF: cuộn từng trang, phóng to/thu nhỏ, nhảy tới số trang.
- Word: hiển thị chữ, hình, bảng; đổi cỡ chữ; mục lục theo tiêu đề.
- Danh sách 8 file mở gần đây. Nút Back của điện thoại quay về màn hình chính.

- **Ghi chú** trên PDF và Word: bút vẽ với bảng màu đầy đủ, tẩy, ô chữ (đậm, nghiêng, gạch chân,
  phông có chân Times New Roman / không chân Arial, cỡ chữ, màu), hoàn tác. Ghi chú được lưu trong app.
- **Soạn thảo Word**: bấm nút “Sửa” để gõ, đổi kiểu tiêu đề, phông, cỡ, màu chữ, tô nền, căn lề,
  danh sách, thụt lề, chèn bảng và ảnh, hoàn tác / làm lại; lưu ra file **.docx** mở được bằng Word.
- **Excel**: xem và sửa ô, nhiều trang tính, thêm dòng / cột / trang; lưu lại file (.xlsx, .xls, .csv).

Giới hạn: file `.doc` đời cũ chỉ đọc được chữ và bảng (không có định dạng, ảnh) và lưu lại thành `.docx`.
Excel không tự tính lại công thức (Excel / Google Sheets sẽ tính khi mở file). Soạn thảo Word không có
chia trang, đầu trang / chân trang, chú thích hay theo dõi thay đổi.

---

## Cách 1: Để GitHub build giúp (không cần cài gì)

1. Tạo tài khoản tại <https://github.com> (miễn phí).
2. Tạo repository mới (nút **New**), đặt tên ví dụ `doc-reader`, chọn **Private** nếu muốn.
3. Trong repository, chọn **Add file → Upload files**, kéo **toàn bộ nội dung** thư mục này vào
   (gồm cả thư mục `.github`, `app` và các file `.kts`), rồi bấm **Commit changes**.
   - Nếu trình duyệt không cho tải thư mục `.github` (thư mục ẩn), hãy tạo file bằng
     **Add file → Create new file**, gõ tên `.github/workflows/build-apk.yml` và dán nội dung file đó vào.
4. Mở tab **Actions**. Lần chạy “Build APK” sẽ tự bắt đầu, mất khoảng 3–6 phút.
5. Khi có dấu ✓ xanh, bấm vào lần chạy đó, kéo xuống mục **Artifacts**, tải **DocReader-apk** (file .zip).
6. Giải nén để lấy file `app-release.apk`, gửi sang điện thoại (qua Zalo “Cloud của tôi”, cáp USB…).
7. Trên điện thoại, chạm vào file APK để cài. Nếu máy hỏi, cho phép **“Cài ứng dụng không rõ nguồn gốc”**
   cho ứng dụng đang mở file (Zalo, Tệp…).

## Cách 2: Build bằng Android Studio

1. Cài Android Studio: <https://developer.android.com/studio>
2. **File → Open**, chọn thư mục này. Đợi Android Studio đồng bộ Gradle (lần đầu cần mạng).
3. Cắm điện thoại (đã bật *Gỡ lỗi USB*) rồi bấm ▶ **Run**, hoặc
   **Build → Build App Bundle(s) / APK(s) → Build APK(s)** để lấy file APK.

Lần build đầu, app tự tải hai thư viện đọc tài liệu (pdf.js và mammoth.js) vào
`app/src/main/assets/lib/`. Sau đó không cần mạng nữa.

---

## Cập nhật app

App có hai phần:

| Phần | File | Cập nhật thế nào |
|---|---|---|
| **Giao diện và tính năng đọc** | `app/src/main/assets/index.html` | Sửa file này rồi Commit. GitHub Pages đăng bản mới (khoảng 1 phút), lần mở app tiếp theo sẽ hiện **“Đã có phiên bản mới → Tải lại”**. Không cần APK mới. |
| **Khung app** | Kotlin, AndroidManifest, biểu tượng, build.gradle | Cần build APK mới (tự chạy trong Actions) rồi cài đè lên app cũ. |

Giao diện cũng dùng được trên trình duyệt (cả iPhone) tại
<https://lexuanbach-git.github.io/doc-reader/>.

### Thiết lập một lần
1. **Bật GitHub Pages:** Settings → Pages → *Build and deployment* → Source: **GitHub Actions**.
2. **Thêm khoá ký** (để mọi bản APK cài đè được): Settings → Secrets and variables → Actions →
   **New repository secret**, tạo hai secret `KEYSTORE_BASE64` và `KEYSTORE_PASSWORD`.
   Không bao giờ đưa file khoá `.jks` hay mật khẩu vào kho chứa, vì kho đang công khai.

## Dùng với Zalo

Trong cuộc trò chuyện, chạm vào file → **Mở bằng ứng dụng khác** (hoặc **Chia sẻ**) → chọn **Đọc tài liệu**.
Chọn **Luôn luôn** nếu muốn lần sau tự mở bằng app này.

## Cấu trúc

| Đường dẫn | Nội dung |
|---|---|
| `app/src/main/assets/index.html` | Giao diện đọc tài liệu (HTML/JS) |
| `app/src/main/java/vn/docreader/MainActivity.kt` | Khung app: WebView, nhận file từ Zalo, nút Back |
| `app/src/main/AndroidManifest.xml` | Khai báo loại file app mở được |
| `app/build.gradle.kts` | Cấu hình build, tự tải thư viện |
| `.github/workflows/build-apk.yml` | Build APK tự động trên GitHub |

## Đưa lên CH Play

Bản hiện tại ký bằng khoá debug để cài thử được ngay. Muốn đưa lên CH Play, cần tạo khoá ký riêng
(Android Studio: **Build → Generate Signed App Bundle**) và đổi `signingConfig` trong `app/build.gradle.kts`.
