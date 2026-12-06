# Luna Camera (Lumia 8.1 Pro UI × Canon Color × Insta360 Luna Ultra Video)

Ứng dụng máy ảnh Android mã nguồn hiện đại (**Kotlin + Jetpack Compose + Camera2 API + OpenGL ES 3.0**) mang phong cách vòng xoay huyền thoại **Lumia Camera 8.1 (Windows Mobile)**, tối ưu sâu phần cứng cho **Google Pixel 7a** và **vivo iQOO Z10x 5G (bản nội địa Trung Quốc chạy OriginOS 5)**.

---

## Tính năng nổi bật

- **Giao diện Lumia Camera 8.1 chuẩn Windows Mobile**:
  - Thanh điều khiển trên cùng: Flash, WB (Cân bằng trắng), MF (Lấy nét tay), ISO, S (Tốc độ màn trập), EV (Bù sáng).
  - **Kéo nút chụp lên trên** để bung đồng thời **5 vòng xoay đồng tâm Lumia Pro** điều khiển trực tiếp bằng ngón tay cái kèm phản hồi rung (haptic).
  - Tích hợp sẵn Adaptive App Icon Luna Camera và bộ 18 vector icon phong cách Metro tối giản.
- **Chế độ chụp ảnh & quay video đầy đủ**:
  - **Ảnh thường 12MP** (`PHOTO_12MP`): Binned chất lượng cao, giảm nhiễu tối ưu.
  - **Độ phân giải tối đa không crop** (`MAX`): Kích hoạt `SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION` (API 31+) xuất ảnh gốc **64MP trên Pixel 7a** và **50MP trên iQOO Z10x** giữ nguyên tỉ lệ cảm biến không crop.
  - **Chụp góc siêu rộng (0.5x)**: Hoạt động với ống kính siêu rộng 13MP trên Google Pixel 7a; **tự động ẩn hoàn toàn trên vivo iQOO Z10x 5G** (do máy không có camera siêu rộng và lọc bỏ cảm biến đo độ sâu 2MP).
  - **Chụp Chân dung (Portrait)** & **Chụp Xóa phông (Bokeh)**: Điều chỉnh khẩu độ giả lập `f/1.4 – f/5.6`, tách nền mượt, bảo toàn điểm sáng bokeh.
  - **Camera trước**: Hỗ trợ chuyển đổi nhanh, tùy chọn lật gương và tối ưu tông da Canon Portrait.
  - **Quay video chất lượng cao + ghi âm Stereo 48kHz (192/256/320 kbps AAC-LC)**: Hỗ trợ `1080p 30/60fps`, `4K 30/60fps` (tự động nhận diện năng lực phần cứng ISP của từng thiết bị).
- **Khoa học màu sắc (Color Science) riêng biệt cho Ảnh & Video**:
  - **Màu ảnh chụp tối ưu theo máy ảnh Canon (EOS R / Digic X)**: Tông da hồng hào ấm áp tự nhiên, màu đỏ sâu giàu sắc độ, màu xanh lá thiên ngọc lục bảo tự nhiên (bớt gắt vàng kiểu điện thoại), chuyển vùng sáng mượt mà (filmic highlight roll-off).
  - **Màu video tối ưu theo Insta360 Luna Ultra (Leica Summicron)**: Xử lý thời gian thực bằng GPU **OpenGL ES 3.0 GLSL Shader** ghi thẳng vào tệp MP4 (`Leica Vivid`, `PureVideo HDR`, `I-Log Flat`) với vi tương phản sắc nét, vùng tối sạch, bầu trời xanh sâu chuẩn điện ảnh.

---

## Tối ưu sâu theo từng thiết bị

| Hạng mục | Google Pixel 7a (`lynx`) | vivo iQOO Z10x 5G CN (`V2445A` / OriginOS 5) |
| :--- | :--- | :--- |
| **Vi xử lý** | Google Tensor G2 | MediaTek Dimensity 7300 (MT6878) |
| **Ảnh tối đa không crop** | 64MP (Sony IMX787) | 50MP Full-Res |
| **Camera góc siêu rộng** | Bật (`0.5x` 13MP IMX712) | **Tắt & Ẩn hoàn toàn** (bỏ qua cảm biến phụ 2MP) |
| **Quay video** | 1080p 30/60fps, 4K 30/60fps (HEVC 85Mbps) | 1080p 30/60fps, 4K 30fps (HEVC 48Mbps, tránh lỗi drop-frame HAL OriginOS 5) |
| **Chống rung** | OIS + Preview Stabilization (API 33+) | OIS + EIS chuẩn Video Stabilization |

---

## Hướng dẫn tải lên GitHub và tự động dựng tệp APK

Dự án đã tích hợp sẵn **GitHub Actions CI** (`.github/workflows/android-build.yml`) để dựng APK hoàn toàn tự động trên máy chủ GitHub — không cần cài Android Studio trên máy tính!

1. Giải nén tệp `LunaCamera-GitHub.zip`.
2. Tạo một Repository mới trên GitHub (ví dụ: `LunaCamera`).
3. Tải toàn bộ thư mục bên trong `LunaCamera/` lên nhánh `main` (đảm bảo thư mục `.github/workflows/android-build.yml` nằm ở gốc repository).
4. Mở tab **Actions** trên GitHub → chọn workflow **Build Luna Camera APK** (sẽ tự động chạy sau khi push, hoặc bấm **Run workflow**).
5. Sau khoảng 2–3 phút, kéo xuống mục **Artifacts** để tải tệp **`LunaCamera-Release-APK`** hoặc **`LunaCamera-Debug-APK`** về cài trực tiếp lên Pixel 7a / iQOO Z10x 5G.
