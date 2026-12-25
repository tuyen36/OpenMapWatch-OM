# OpenMapWatch-OM

OpenMapWatch phiên bản dùng **Organic Maps Android SDK** (renderer, bản đồ ngoại tuyến, tìm kiếm offline, tải vùng bản đồ, chỉ đường/dẫn đường) thay cho MapLibre + Photon/Nominatim + Valhalla/OSRM.

## Trạng thái

- **Bước 1 (xong):** khung app + bản đồ Organic Maps SDK (kéo/phóng, vị trí của tôi, chạm xem địa điểm).
- Bước 2: tải vùng bản đồ (Việt Nam) + tìm kiếm offline.
- Bước 3: chỉ đường + dẫn đường offline (RoutingController/RoutingInfo) + TTS tiếng Việt.
- Bước 4: màn hình phụ HTTP cho BlackBerry 9800 / trình duyệt cũ (port từ OpenMapWatch v1.3).
- Bước 5: test trên điện thoại thật.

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
- AGP `9.4.1`, Gradle `9.8.2`, `compileSdk 37`, `targetSdk 36`, `minSdk 24`, JDK 21.
- Bản quyền: mã nguồn Apache-2.0; dữ liệu bản đồ © OpenStreetMap contributors (ODbL) theo Organic Maps binary data license.
