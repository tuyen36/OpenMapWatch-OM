# OpenMapWatch BB (BlackBerry 9800)

Ứng dụng Java ME (MIDP 2.0 / CLDC 1.1, JSR-82 Bluetooth SPP) cho BlackBerry 9800: nhận ảnh bản đồ JPEG 480×360 + HUD dẫn đường từ ứng dụng Android OpenMapWatch-OM qua Bluetooth, **không cần Wi-Fi, 3G hay trình duyệt**.

## Cài đặt lên BB 9800

Tải artifact `OpenMapWatchBB` từ GitHub Actions (hoặc Release tag `bb-client-latest`):
- `OpenMapWatchBB.cod` — file cài đặt chính.
- `OpenMapWatchBB.jad` + `OpenMapWatchBB.jar` — dùng khi cài OTA/cục bộ (đặt cả 3 file cùng thư mục).

Cách cài `.cod`:
- **BlackBerry Desktop Software** → Application Loader → Add → chọn `OpenMapWatchBB.cod`.
- Hoặc **JavaLoader** tương thích OS 6: `javaloader load OpenMapWatchBB.cod` (dùng khi BB đã bật gỡ lỗi/chế độ nhà phát triển và kết nối USB).

Ứng dụng **không ký số** và chỉ dùng API chuẩn MIDP/JSR-82 (không dùng API RIM cần ký). Một số máy có thể cần cho phép cài ứng dụng không ký trong Cài đặt bảo mật; máy thuộc quản lý doanh nghiệp (IT policy) có thể chặn cài đặt.

## Sử dụng

1. **Android:** mở OpenMapWatch-OM → bấm nút **Màn hình phụ (BlackBerry)** → cấp quyền thông báo/Bluetooth ("Thiết bị lân cận") nếu được hỏi → bật Bluetooth khi hộp thoại yêu cầu. Nếu đã từ chối nhiều lần và hệ thống không hỏi lại, bấm **Cấp quyền Bluetooth** → **Mở cài đặt** → bật **Thiết bị lân cận / Bluetooth** cho OpenMapWatch OM rồi quay lại app; app tự thử lại. Hộp thoại hiện trạng thái Bluetooth và tên Bluetooth của điện thoại. Nếu BB chưa thấy điện thoại khi ghép đôi, bấm **Bật tìm thấy** (điện thoại ở chế độ tìm thấy ~5 phút).
2. **BB 9800:** Cài đặt → Bluetooth → ghép đôi (pair) với điện thoại Android. Nên ghép đôi trước khi mở ứng dụng.
3. **BB 9800:** mở **OpenMapWatch BB**:
   - Lần đầu: chọn điện thoại trong danh sách thiết bị đã ghép/đã biết; bấm **Tìm mới** để quét thiết bị xung quanh; hoặc **Nhập MAC** (12 ký tự hex, có hoặc không có dấu `:`/`-`).
   - MAC được lưu vào RecordStore; các lần sau app tự kết nối lại và tự thử lại mỗi ~2 giây khi mất kết nối.
   - Nên trượt bàn phím để xoay ngang (canvas 480×360 khớp đúng ảnh bản đồ). Ở chiều dọc, ảnh được căn giữa và cắt bớt 60 px mỗi bên.
   - Phím menu: **Đổi thiết bị**, **Kết nối lại**, **Thoát**.
4. Giữ ứng dụng Android đang mở ở foreground: màn hình điện thoại sáng liên tục và ảnh bản đồ được chụp trực tiếp từ MapView. Rời app Android hoặc bấm **Tắt màn hình phụ** (hộp thoại/thanh thông báo) sẽ dừng cả HTTP lẫn Bluetooth.

## Kết nối và giao thức

- Android mở RFCOMM SPP bằng `listenUsingRfcommWithServiceRecord("OpenMapWatch OM", 00001101-0000-1000-8000-00805F9B34FB)`; phục vụ 1 BB một lúc.
- BB tìm service bằng SDP (UUID 0x1101), thử các mức bảo mật `AUTHENTICATE_ENCRYPT` → `AUTHENTICATE_NOENCRYPT` → `NOAUTHENTICATE_NOENCRYPT`; nếu SDP lỗi thì thử kênh RFCOMM 1–3 trực tiếp (có xác thực/mã hóa rồi không xác thực).
- Frame nhị phân big-endian:

  `"OMW1"` (4 byte) | `int instructionLen` | `int detailLen` | `int footerLen` | `int jpegLen` | instruction UTF-8 | detail UTF-8 | footer UTF-8 | JPEG

  Text tối đa 1024 byte mỗi mục (Android cắt theo biên ký tự UTF-8), JPEG tối đa 512 KiB. `jpegLen = 0` nghĩa là không có ảnh mới: BB giữ ảnh cũ (hoặc hiện thông báo chờ bản đồ nếu chưa từng có ảnh).
- Android gửi frame đầu tiên ngay khi BB kết nối, sau đó gộp thay đổi HUD/ảnh (~60 ms) và gửi khi HUD `version` hoặc ảnh (`mapJpegAt`) đổi. Khi rảnh, Android vẫn chụp ảnh mới mỗi ~3 giây.
- BB đóng kết nối nếu 15 giây không nhận được frame (watchdog) rồi tự kết nối lại; nếu Bluetooth tắt sẽ hiện thông báo và chờ bật lại.

## Build

Workflow `.github/workflows/build-bb-client.yml` chạy trên GitHub Actions:
1. Tải tool đã ghim phiên bản + kiểm tra SHA-256: ECJ 3.12.3, ProGuard 6.2.2, `rapc.jar`, `net_rim_api.jar` (từ commit ghim của `HanikLZ/bb-rpac`).
2. Biên dịch bằng ECJ `-source 1.3 -target 1.3 -encoding UTF-8` để ra bytecode Java 1.3 (tránh `StringBuilder` — CLDC 1.1 chỉ có `StringBuffer`).
3. Đóng gói jar rồi chạy ProGuard `-microedition` (`-dontobfuscate -dontoptimize -dontshrink`) để thêm thuộc tính `StackMap` (preverify CLDC).
4. Chạy `rapc` (`-midlet -nojar`) tạo `OpenMapWatchBB.cod`/`.jad`; vá `MIDlet-Jar-Size` trong `.jad` theo kích thước `OpenMapWatchBB.jar`.
5. Upload artifact `OpenMapWatchBB` và cập nhật Release `bb-client-latest`.

Chưa test runtime trên BB 9800 thật hoặc giả lập; pipeline build đã được kiểm chứng tạo ra `.cod` hợp lệ về mặt công cụ.

## Cấu trúc

- `src/com/tuyen36/openmapwatch/bb/OpenMapWatchBB.java` — MIDlet: chọn thiết bị, quét, nhập MAC, lưu RecordStore.
- `src/com/tuyen36/openmapwatch/bb/CompanionConnection.java` — kết nối SPP, đọc frame OMW1, giải mã JPEG, tự kết nối lại, watchdog.
- `src/com/tuyen36/openmapwatch/bb/SppSearch.java` — tìm service SPP qua SDP.
- `src/com/tuyen36/openmapwatch/bb/MacRemoteDevice.java` — tạo `RemoteDevice` từ địa chỉ MAC đã lưu.
- `src/com/tuyen36/openmapwatch/bb/MapCanvas.java` — canvas 480×360: ảnh bản đồ, HUD hướng dẫn, thanh trạng thái, bản quyền OpenStreetMap.
- `resources/icon.png` — icon 48×48.
- `OpenMapWatchBB.rapc` — cấu hình MIDlet cho rapc (workflow tự điền kích thước jar).
