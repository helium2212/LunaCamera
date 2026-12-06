# Luna Camera v2.0 (Lumia 8.1 Pro UI × Canon Color × Insta360 Luna Ultra Video)

Bản cập nhật **v2.0** đã sửa triệt để lỗi biên dịch GitHub Actions (`IntArray.orEmpty()`, type inference Kotlin 2.0 `getApplication()`, tự động chấp nhận Android SDK licenses) cùng toàn bộ lỗi hiển thị/vận hành trên máy thật.

## Nâng cấp chính trong v2.0

1. **Sửa lỗi biên dịch GitHub Actions (100% sạch lỗi Kotlin 2.0 / AGP 8.5.2)**:
   - Sửa lỗi gọi `.orEmpty()` trên `IntArray?` trong `LunaCameraEngine.kt` (nguyên nhân chính gây lỗi `Build Debug APK` thất bại).
   - Sửa lỗi suy luận kiểu `getApplication()` trên Kotlin 2.0 K2 trong `CameraViewModel.kt`.
   - Chuẩn hóa toàn bộ hằng số `CameraMetadata.*` và bổ sung bước chấp nhận giấy phép Android SDK tự động trong `.github/workflows/android-build.yml`.
2. **Sửa lỗi xoay khung hình & méo tỉ lệ (OpenGL ES 3.0)**:
   - Tự động bù góc xoay theo `SENSOR_ORIENTATION` (90° camera sau / 270° camera trước) và căn tỉ lệ **Center-Crop không méo hình** trên màn hình dọc.
   - Luồng video đẩy vào `MediaRecorder` giữ nguyên khung hình ngang 1:1 kết hợp `orientationHint` chuẩn, đảm bảo video 1080p/4K 30/60fps thẳng đứng và sắc nét.
3. **Tối ưu RAM giảm 50% cho ảnh 64MP/50MP không crop + HAL Fallback**:
   - Xử lý màu Canon **tại chỗ (in-place mutable bitmap)** giúp giảm một nửa dung lượng RAM đỉnh khi chụp 64MP trên Pixel 7a và 50MP trên iQOO Z10x.
   - Tự động chuyển sang luồng ảnh gốc lớn nhất nếu HAL của firmware từ chối chế độ `MAXIMUM_RESOLUTION`.
4. **Xóa phông AI ngoại tuyến (Offline ML Kit Segmentation)**:
   - Tích hợp sẵn mô hình AI tách người ngay trong APK (**không cần Google Play Services** → hoạt động trơn tru trên cả **Google Pixel 7a** lẫn **vivo iQOO Z10x 5G bản nội địa Trung Quốc chạy OriginOS 5**). Tự động chuyển về bokeh quang học khi chụp đồ vật/hoa lá.
5. **Tương thích sâu OriginOS 5 & Cử chỉ Lumia mượt mà**:
   - Ưu tiên dùng chế độ cân bằng trắng phần cứng của HAL kết hợp hiệu chỉnh GPU shader để tránh chớp sáng trên chip MediaTek Dimensity 7300.
   - Hợp nhất cử chỉ chạm chụp và kéo mở 5 vòng xoay Pro trên cùng 1 bộ xử lý cảm ứng không xung đột.
