# OpenMapWatch-OM

OpenMapWatch phiên bản dùng **Organic Maps Android SDK** (renderer, bản đồ ngoại tuyến, tìm kiếm offline, tải vùng bản đồ, chỉ đường/dẫn đường) thay cho MapLibre + Photon/Nominatim + Valhalla/OSRM.

## Trạng thái

- **Bước 1 (xong):** khung app + bản đồ Organic Maps SDK (kéo/phóng, vị trí của tôi, chạm xem địa điểm).
- **Bước 2 (xong):** tải vùng bản đồ ngoại tuyến (tìm vùng, ví dụ "Việt Nam"; tải/cập nhật/hủy, tiến trình, kiểm tra dung lượng) + tìm kiếm địa điểm/danh mục offline trên các vùng đã tải (chạm kết quả để đưa bản đồ tới nơi đó).
- **Bước 3 (xong):** chỉ đường + dẫn đường ngoại tuyến (RoutingController/RoutingInfo) cho Đi bộ / Xe đạp / Ô tô, tự tải bản đồ còn thiếu khi tính lộ trình, HUD hướng dẫn rẽ + TTS tiếng Việt.
- **Bước 4 (xong):** màn hình phụ HTTP cho BlackBerry 9800 / trình duyệt cũ — foreground service mở HTTP server (cổng 8080–8091), trang HTML siêu nhẹ 480×360 (`/`, `/map.jpg`, `/info.txt`), ảnh bản đồ chụp từ MapView bằng PixelCopy và HUD dẫn đường cập nhật liên tục qua WiFi/hotspot.
- Bước 5: test trên điện thoại thật + BB 9800.

## Hướng dẫn dùng nhanh

- Nút ⬇ (góc trên phải): tìm vùng bản đồ (gõ `Việt Nam`, `Vietnam`…), chọn vùng rồi bấm **Tải vùng bản đồ**. Cần mạng WiFi/3G lần đầu; sau đó bản đồ dùng hoàn toàn ngoại tuyến. Có thể hủy giữa chừng; lỗi mạng bấm **Thử lại**.
- Nút 🔍 (góc trên phải): tìm địa điểm/danh mục trong các vùng đã tải (ví dụ `cà phê`, `chợ Bến Thành`, `bệnh viện`) — không cần mạng. Chạm kết quả để bản đồ di chuyển tới địa điểm và hiện thông tin.
- **Chỉ đường:** chạm một địa điểm trên bản đồ → bấm **Chỉ đường** trên thanh thông tin. Chọn phương tiện (Đi bộ / Xe đạp / Ô tô) trong bảng Lộ trình; đổi phương tiện sẽ tính lại đường. Cần bật GPS/quyền vị trí để lấy điểm đi từ vị trí hiện tại. Nếu thiếu bản đồ, bấm **Tải bản đồ còn thiếu** rồi đợi tải xong (tự tính lại đường).
- **Dẫn đường:** khi lộ trình đã sẵn sàng, bấm **Bắt đầu dẫn đường** để xem hướng dẫn rẽ, khoảng cách tới ngã rẽ, tổng quãng đường/thời gian/giờ đến nơi và nghe đọc bằng giọng tiếng Việt (máy cần có giọng TTS tiếng Việt, ví dụ Google Speech Services / cài giọng Việt trong Cài đặt → Ngôn ngữ → Chuyển văn bản thành giọng nói). Nút **Giọng: Bật/Tắt** bật tắt đọc; **Kết thúc dẫn đường** dừng và đóng bảng.
- Lưu ý: chưa có foreground service vị trí nên khi rời app (về màn hình chính) quá trình dẫn đường sẽ tự dừng; lộ trình đang lập vẫn giữ khi quay lại.
- **Màn hình phụ (BlackBerry 9800 / trình duyệt cũ):** bấm nút màn hình phụ (góc trên phải, dưới nút tải bản đồ). App mở HTTP server và hiện hộp thoại kèm địa chỉ dạng `http://<ip>:<cổng>/` (ví dụ `http://192.168.43.1:8080/`). Trên BB 9800, nối cùng WiFi/hotspot với điện thoại rồi mở địa chỉ đó bằng trình duyệt. Trang tự cập nhật ảnh bản đồ 480×360 + câu hướng dẫn rẽ, khoảng cách, quãng đường/thời gian/giờ đến nơi. Giữ ứng dụng đang mở trên điện thoại (màn hình điện thoại sẽ sáng liên tục khi bật màn hình phụ); rời app hoặc bấm **Tắt màn hình phụ** (trong hộp thoại hoặc trên thanh thông báo) để dừng server. Trên Android 13+ app sẽ xin quyền thông báo (không bắt buộc để chạy server).

## Build (GitHub Actions)

Workflow `.github/workflows/build-apk.yml`:
- Tải repo Maven của Organic Maps SDK (arm64) từ Release `sdk-arm64-1` của fork `tuyen36/organicmaps`.
- Build `assembleDebug` với `-PsdkRepository=...`, upload artifact và cập nhật Release `om-debug-latest` với file `OpenMapWatch-OM-debug.apk`.

## Build local

Yêu cầu: JDK 21, Android SDK Platform 37. SDK Organic Maps đã build sẵn nằm ở `..\om-sdk-repo\maven\repository`.

```powershell
.\gradlew.bat assembleDebug -PsdkRepository="C:/Users/DESKTOP/Documents/Default Project/om-sdk-repo/maven/repository"
```

## Công nghệ

- Organic Maps Android SDK `0.0.0-sdk-check` (`app.organicmaps.sdk:sdk`, `maps-world`), arm64-v8a.
- Màn hình phụ: `CompanionScreenService` (foreground service `location|specialUse`), `ServerSocket` thuần Java + luồng mỗi kết nối, ảnh bản đồ chụp bằng `PixelCopy` từ `MapView` (SurfaceView) rồi cắt 4:3 và nén JPEG 480×360; phía BB dùng HTML/CSS đơn giản + `XMLHttpRequest` (ES3), không thư viện ngoài, không HTTPS.
- AGP `9.4.1`, Gradle `9.8.2`, `compileSdk 37`, `targetSdk 36`, `minSdk 24`, JDK 21.
- Bản quyền: mã nguồn Apache-2.0; dữ liệu bản đồ © OpenStreetMap contributors (ODbL) theo Organic Maps binary data license.
