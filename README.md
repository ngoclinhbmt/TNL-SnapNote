# TNL SnapNote

Sổ tay ghi chú bằng ảnh chụp màn hình (Android, b1).

- Thẻ chính (chủ đề, không giới hạn) → thẻ con (tiêu đề, tối đa 100 trang A4).
- Phiên chụp: nút nổi nhỏ nép mép (tự ẩn khi chụp) hoặc ô Quick Settings "TNL chụp".
- Sửa ảnh: oval, khung, mũi tên, chữ, bút; mô tả dưới mỗi ảnh; Next để chụp tiếp.
- Xuất PDF A4: ảnh dọc trái/mô tả phải, ảnh ngang trên/mô tả dưới, 2 ảnh/trang; bìa + mục lục.

Build: GitHub Actions → artifact `TNL-SnapNote-b<số build>-<commit>.apk`.
Số build nằm trong `version.properties`.

Ký APK: mặc định dùng `keystore/dev.jks` (khoá thử nghiệm). Có thể thay bằng
Secrets `KEYSTORE_BASE64`, `KS_PASS`, `KS_ALIAS`, `KS_KEY_PASS`.
