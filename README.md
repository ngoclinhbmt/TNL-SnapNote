# TNL SnapNote

Sổ tay ghi chú bằng ảnh chụp màn hình (Android, b1).

- Thẻ chính (chủ đề, không giới hạn) → thẻ con (tiêu đề, tối đa 100 trang A4).
- Phiên chụp: nút nổi nhỏ nép mép (tự ẩn khi chụp) hoặc ô Quick Settings "TNL chụp".
- Sửa ảnh: oval, khung, mũi tên, chữ, bút; mô tả dưới mỗi ảnh; Next để chụp tiếp.
- Xuất PDF A4: ảnh dọc trái/mô tả phải, ảnh ngang trên/mô tả dưới, 2 ảnh/trang; bìa + mục lục.

Đồng bộ (b2): Cài đặt → Tài khoản → Đăng nhập bằng Google. Dữ liệu ở
My Drive/TNL SnapNote (notebook.json + images/), quyền drive.file.
Cần Google Cloud project "tnl-snapnote" với OAuth client Android
(com.tnl.snapnote + SHA-1 của keystore) và client Web (WEB_CLIENT_ID trong app/build.gradle.kts).

Build: GitHub Actions → artifact `TNL-SnapNote-b<số build>-<commit>.apk`.
Số build nằm trong `version.properties`.

Ký APK: mặc định dùng `keystore/dev.jks` (khoá thử nghiệm). Có thể thay bằng
Secrets `KEYSTORE_BASE64`, `KS_PASS`, `KS_ALIAS`, `KS_KEY_PASS`.

## Bản Windows (b3)

Thư mục `desktop-rs` (Rust + Slint, từ b5). Cùng định dạng dữ liệu (`notebook.json` + `images/`) với Android.
- Phím tắt mặc định: Ctrl+Alt+Shift+S (chụp vùng), Ctrl+Alt+Shift+A (toàn màn hình) – đăng ký bằng Win32 RegisterHotKey.
- Chạy ẩn dưới khay hệ thống, tự chạy cùng Windows (HKCU\...\Run, `--tray`).
- Đăng nhập Google qua trình duyệt (loopback + PKCE), OAuth client loại Desktop app: client_id trong
  `desktop-rs/src/net.rs`, client_secret lấy từ GitHub Secret `DESKTOP_CLIENT_SECRET` (biến `TNL_CLIENT_SECRET`) lúc build.
- Dữ liệu: %APPDATA%\TNL SnapNote\data\notebook.
- Build: workflow "Build PC (Windows)" → `TNL-SnapNote-PC-b<số>-<commit>.msi` và `...-portable.zip`.
