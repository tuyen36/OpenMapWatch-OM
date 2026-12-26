# OpenMapWatch-OM

OpenMapWatch phiên bản dùng **Organic Maps Android SDK** (renderer, bản đồ ngoại tuyến, tìm kiếm offline, tải vùng bản đồ, chỉ đường/dẫn đường) thay cho MapLibre + Photon/Nominatim + Valhalla/OSRM.

## Trạng thái

- **Bước 1 (xong):** khung app + bản đồ Organic Maps SDK (kéo/phóng, vị trí của tôi, chạm xem địa điểm).
- **Bước 2 (xong):** tải vùng bản đồ ngoại tuyến (tìm vùng, ví dụ "Việt Nam"; tải/cập nhật/hủy, tiến trình, kiểm tra dung lượng) + tìm kiếm địa điểm/danh mục offline trên các vùng đã tải (chạm kết quả để đưa bản đồ tới nơi đó).
- **Bước 3 (xong):** chỉ đường + dẫn đường ngoại tuyến (RoutingController/RoutingInfo) cho Đi bộ / Xe đạp / Ô tô, tự tải bản đồ còn thiếu khi tính lộ trình, HUD hướng dẫn rẽ + TTS tiếng Việt.
- **Bước 4 (xong):** màn hình phụ cho BlackBerry 9800 — foreground service vừa mở HTTP server (cổng 8080–8091, trang HTML siêu nhẹ 480×360 cho trình duyệt cũ) vừa mở Bluetooth SPP server (RFCOMM, UUID SPP chuẩn). Ảnh bản đồ chụp từ MapView bằng PixelCopy + HUD dẫn đường được gửi liên tục qua WiFi/hotspot hoặc qua ứng dụng Java ME **OpenMapWatch BB** (`bb-client/`) mà không cần WiFi/3G/trình duyệt.
- **Bước 5 (xong):** nhấn giữ một điểm trên bản đồ để mở bảng hành động (**Chỉ đường** / **Lưu vị trí này**); danh sách **Vị trí đã lưu (★)** (xem trên bản đồ, chỉ đường nhanh, xóa, bỏ lưu); la bàn được dời xuống ngay bên trái cụm nút zoom (và nằm trên góc phải bảng lộ trình khi đang chỉ đường); nút bật/tắt **chế độ sáng/tối thủ công** áp dụng cho cả giao diện lẫn style bản đồ và được ghi nhớ giữa các lần mở.
- **Bước 6 (xong):** **dẫn đường nền + tắt màn hình** — `NavigationService` (foreground service `location` + wake lock) giữ GPS, lộ trình và TTS chạy khi app ở nền hoặc màn hình tắt; thanh thông báo hiển thị hướng dẫn sắp tới và nút **Kết thúc**. Màn hình không còn bị ép sáng khi dẫn đường (chỉ màn hình phụ cần sáng để chụp bản đồ).
- Bước 7: cho màn hình phụ BB chạy khi tắt màn hình, rồi test trên điện thoại thật + BB 9800 (chưa có thiết bị thật để kiểm thử runtime; bản BB client đã build thành công `.cod`).

## Hướng dẫn dùng nhanh

- Nút ⬇ (góc trên phải): tìm vùng bản đồ (gõ `Việt Nam`, `Vietnam`…), chọn vùng rồi bấm **Tải vùng bản đồ**. Cần mạng WiFi/3G lần đầu; sau đó bản đồ dùng hoàn toàn ngoại tuyến. Có thể hủy giữa chừng; lỗi mạng bấm **Thử lại**.
- Nút 🔍 (góc trên phải): tìm địa điểm/danh mục trong các vùng đã tải (ví dụ `cà phê`, `chợ Bến Thành`, `bệnh viện`) — không cần mạng. Chạm kết quả để bản đồ di chuyển tới địa điểm và hiện thông tin.
- **Nhấn giữ trên bản đồ:** giữ một điểm (địa điểm hoặc điểm bất kỳ trên bản đồ) khoảng 0,4 giây → mở bảng hành động với **Chỉ đường** và **Lưu vị trí này** (nếu đã lưu thì hiện sao ★ và nút **Bỏ lưu vị trí này**). Chạm thường vào địa điểm vẫn mở thanh thông tin kèm nút **Chỉ đường** như cũ.
- **Vị trí đã lưu (★):** nút ngôi sao ở góc trên phải mở danh sách các vị trí đã lưu (lưu cục bộ trong app, không cần mạng). Chạm một dòng để đưa bản đồ tới vị trí đó kèm nút **Chỉ đường**; nút mũi tên trên mỗi dòng để chỉ đường ngay; nút thùng rác để xóa. Muốn bỏ lưu, nhấn giữ lại đúng điểm đó rồi chọn **Bỏ lưu vị trí này**.
- **Chế độ sáng/tối thủ công:** nút mặt trăng/mặt trời ở góc trên phải chuyển ngay giữa giao diện sáng và tối, đồng thời đổi style bản đồ (Clear/Dark). Lựa chọn được lưu lại cho các lần mở sau; khi chưa từng bấm, app theo chế độ sáng/tối của hệ thống. Đổi chế độ không khởi động lại Activity nên không làm rớt màn hình phụ BB đang chạy.
- **Chỉ đường:** chạm một địa điểm trên bản đồ (hoặc nhấn giữ rồi chọn **Chỉ đường**) → chọn phương tiện (Đi bộ / Xe đạp / Ô tô) trong bảng Lộ trình; đổi phương tiện sẽ tính lại đường. Cần bật GPS/quyền vị trí để lấy điểm đi từ vị trí hiện tại. Nếu thiếu bản đồ, bấm **Tải bản đồ còn thiếu** rồi đợi tải xong (tự tính lại đường).
- **Dẫn đường:** khi lộ trình đã sẵn sàng, bấm **Bắt đầu dẫn đường** để xem hướng dẫn rẽ, khoảng cách tới ngã rẽ, tổng quãng đường/thời gian/giờ đến nơi và nghe đọc bằng giọng tiếng Việt (máy cần có giọng TTS tiếng Việt, ví dụ Google Speech Services / cài giọng Việt trong Cài đặt → Ngôn ngữ → Chuyển văn bản thành giọng nói). Nút **Giọng: Bật/Tắt** bật tắt đọc; **Kết thúc dẫn đường** dừng và đóng bảng.
- **Dẫn đường nền / tắt màn hình:** khi bấm **Bắt đầu dẫn đường**, app bật một foreground service kèm thông báo thường trực (tiêu đề **Đang dẫn đường**, nội dung là hướng dẫn sắp tới + khoảng cách, có nút **Kết thúc**). Bạn có thể bấm nút nguồn tắt màn hình, để máy tự khóa màn hình theo thời gian chờ, hoặc chuyển sang app khác: GPS, cập nhật lộ trình và đọc TTS tiếng Việt vẫn tiếp tục; chạm vào thông báo để mở lại bản đồ với HUD hiện tại, hoặc bấm **Kết thúc** ngay trên thông báo để dừng dẫn đường. Trên Android 13+ app xin quyền **Thông báo** khi bắt đầu dẫn đường (không bắt buộc; nếu từ chối, thông báo dẫn đường có thể không hiện trên thanh kéo nhưng service vẫn chạy). Lưu ý: rời app khi đang *lập* lộ trình (chưa bấm Bắt đầu) vẫn hủy lập như trước; vuốt app khỏi danh sách gần đây sẽ dừng dẫn đường; màn hình phụ BB hiện vẫn chỉ chạy khi app đang mở (sẽ xử lý ở bước sau).
- **Tiết kiệm pin trên MIUI (Poco X3 Pro):** để dẫn đường nền ổn định lâu, vào Cài đặt → Ứng dụng → Quản lý ứng dụng → OpenMapWatch OM → bật **Tự khởi chạy** và chọn **Tiết kiệm pin → Không hạn chế** (hoặc khóa app trong danh sách đa nhiệm).
- **Màn hình phụ (BlackBerry 9800 / trình duyệt cũ, qua WiFi):** bấm nút màn hình phụ (góc trên phải, dưới nút tải bản đồ). App mở HTTP server và hiện hộp thoại kèm địa chỉ dạng `http://<ip>:<cổng>/` (ví dụ `http://192.168.43.1:8080/`). Trên BB 9800, nối cùng WiFi/hotspot với điện thoại rồi mở địa chỉ đó bằng trình duyệt. Trang tự cập nhật ảnh bản đồ 480×360 + câu hướng dẫn rẽ, khoảng cách, quãng đường/thời gian/giờ đến nơi.
- **Màn hình phụ qua Bluetooth (không cần WiFi/trình duyệt):** cài ứng dụng **OpenMapWatch BB** (`bb-client/`, file `OpenMapWatchBB.cod` tải từ artifact/release `bb-client-latest` của GitHub Actions) lên BB 9800. Trên Android 12+ app sẽ xin quyền Bluetooth ("Thiết bị lân cận", và quyền thông báo trên Android 13+, không bắt buộc); bật Bluetooth, bấm **Bật tìm thấy** nếu cần. Manifest vẫn khai báo quyền legacy `BLUETOOTH`/`BLUETOOTH_ADMIN` trên Android 12+ (không giới hạn `maxSdkVersion`) vì MIUI 13 trên Poco X3 Pro kiểm tra thêm quyền này khi mở RFCOMM. Nếu đã từ chối quyền Bluetooth nhiều lần (Android không hỏi lại nữa), bấm **Cấp quyền Bluetooth** → **Mở cài đặt** → bật **Thiết bị lân cận / Bluetooth** cho OpenMapWatch OM rồi quay lại app (app tự thử lại; Wi-Fi vẫn dùng được). Trên BB: Cài đặt → Bluetooth → ghép đôi với điện thoại, mở **OpenMapWatch BB**, chọn điện thoại trong danh sách (hoặc **Tìm mới** / **Nhập MAC**). App BB lưu MAC, tự kết nối lại và hiển thị bản đồ + HUD 480×360 (ngang đẹp nhất; dọc bản đồ căn giữa). Hộp thoại trên Android hiển thị trạng thái Bluetooth (`đang chờ`, `đã kết nối <tên BB>`, lỗi) và tự cập nhật; nút **Bật tìm thấy** mở chế độ tìm thấy ~5 phút. Có thể dùng song song cả WiFi và Bluetooth.
- **Lưu ý chung:** giữ ứng dụng đang mở trên điện thoại khi dùng màn hình phụ (màn hình điện thoại sẽ sáng liên tục khi bật màn hình phụ); rời app hoặc bấm **Tắt màn hình phụ** (trong hộp thoại hoặc trên thanh thông báo) để dừng cả HTTP lẫn Bluetooth. Màn hình phụ chưa chạy khi tắt màn hình (sẽ làm ở bước sau); riêng dẫn đường thì đã chạy nền/tắt màn hình. Chi tiết cài đặt/giao thức BB client xem `bb-client/README.md`.

## Build (GitHub Actions)

Workflow `.github/workflows/build-apk.yml`:
- Tải repo Maven của Organic Maps SDK (arm64) từ Release `sdk-arm64-1` của fork `tuyen36/organicmaps`.
- Build `assembleDebug` với `-PsdkRepository=...`, upload artifact `OpenMapWatch-OM-debug` và cập nhật Release `om-debug-latest` với file `OpenMapWatch-OM-debug.apk`.

Workflow `.github/workflows/build-bb-client.yml`:
- Tải các tool đã ghim phiên bản + SHA-256 (ECJ 3.12.3, ProGuard 6.2.2, `rapc.jar`, `net_rim_api.jar`).
- Biên dịch `bb-client/` ra bytecode Java 1.3 (CLDC 1.1), preverify bằng ProGuard `-microedition`, đóng gói `.cod`/`.jad`/`.jar` bằng rapc.
- Upload artifact `OpenMapWatchBB` và cập nhật Release `bb-client-latest` với `OpenMapWatchBB.cod`, `OpenMapWatchBB.jad`, `OpenMapWatchBB.jar`.

## Build local

Yêu cầu: JDK 21, Android SDK Platform 37. SDK Organic Maps đã build sẵn nằm ở `..\om-sdk-repo\maven\repository`.

```powershell
.\gradlew.bat assembleDebug -PsdkRepository="C:/Users/DESKTOP/Documents/Default Project/om-sdk-repo/maven/repository"
```

## Công nghệ

- Organic Maps Android SDK `0.0.0-sdk-check` (`app.organicmaps.sdk:sdk`, `maps-world`), arm64-v8a.
- Dẫn đường nền: `NavigationService` (foreground service `location`, `PARTIAL_WAKE_LOCK`, thông báo `NotificationCompat` có nút **Kết thúc**). Khi đang dẫn đường, `MainActivity` giữ listener vị trí + routing và xử lý cập nhật GPS/TTS/HUD qua `Handler` main looper kể cả khi Activity đã dừng (màn hình tắt / app ở nền).
- Màn hình phụ: `CompanionScreenService` (foreground service `location|specialUse`), `ServerSocket` thuần Java cho WiFi + `BluetoothServerSocket` RFCOMM SPP (`00001101-0000-1000-8000-00805F9B34FB`, 1 client BB), ảnh bản đồ chụp bằng `PixelCopy` từ `MapView` (SurfaceView) rồi cắt 4:3 và nén JPEG 480×360. Frame Bluetooth nhị phân `OMW1` (big-endian: 4 độ dài + HUD UTF-8 + JPEG, text ≤1024 byte/mục, JPEG ≤512 KiB). Phía BB dùng HTML/CSS + `XMLHttpRequest` (ES3) cho WiFi, hoặc MIDlet Java ME MIDP 2.0/CLDC 1.1 + JSR-82 trong `bb-client/` cho Bluetooth (ECJ + ProGuard `-microedition` + rapc).
- AGP `9.4.1`, Gradle `9.8.2`, `compileSdk 37`, `targetSdk 36`, `minSdk 24`, JDK 21.
- Bản quyền: mã nguồn Apache-2.0; dữ liệu bản đồ © OpenStreetMap contributors (ODbL) theo Organic Maps binary data license.
