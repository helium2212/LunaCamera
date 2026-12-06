# Luna Camera v3.0 (Lumia 8.1 Pro UI × Canon Color × Smart HDR × Insta360 Luna Ultra)

Bản cập nhật **v3.0** tối ưu toàn diện sau khi kiểm thử thực tế trên thiết bị:

1. **Sửa triệt để mọi lỗi chồng chéo giao diện (Zero Overlap)**:
   - Khi mở vòng xoay Lumia Pro hoặc 5 vòng đồng tâm, thanh khẩu độ `f/x.x` và thanh chế độ bên dưới tự động thu gọn mượt mà, chừa khoảng trống hoàn toàn sạch sẽ để xoay vòng bằng ngón cái.
   - Ẩn dải huy hiệu phía trên khi bảng thông số vòng xoay (`LẤY NÉT`, `ISO`, `S`...) hiển thị, không còn đè chữ lên `CANON PORTRAIT` / `CANON COLOR`.
   - Tách riêng nút **CÀI ĐẶT** cố định ở góc phải trên cùng và nút **AUTO** reset riêng biệt; thu gọn khoảng cách thanh chế độ để **VIDEO** cùng toàn bộ chế độ dễ nhìn hơn.
2. **Tối ưu hướng camera & xoay máy thông minh (`OrientationEventListener`)**:
   - Tự động nhận diện góc xoay ngang/dọc thực tế (`0° / 90° / 180° / 270°`) giúp ảnh chụp và video quay ngang hay dọc đều luôn đúng chiều chuẩn.
   - Các icon trên giao diện tự động xoay mượt theo tư thế cầm máy đúng chất Lumia Camera 8.1.
3. **Tối ưu tốc độ chụp cực nhanh (Zero-Shutter-Lag + Xử lý đa nhân)**:
   - Mở khóa nút chụp ngay lập tức sau khi cảm biến ghi nhận xong khung hình (`onCaptureCompleted`) kèm hiệu ứng chớp màn trập mượt mà — có thể chụp liên tiếp không phải chờ.
   - Tăng tốc xử lý màu Canon gấp **5–8 lần** bằng bộ lọc **Skia C++ `ColorMatrixColorFilter`** kết hợp chia luồng song song trên toàn bộ nhân CPU.
4. **Bổ sung HDR đầy đủ (`AUTO / BẬT / TẮT`)**:
   - Nút bật/tắt **HDR** trực tiếp trên thanh trên cùng.
   - Kết hợp **Hardware Camera2 HDR Scene + High-Quality Tonemap** với thuật toán **Smart Multi-Scale Local Tone-Mapping HDR** (cứu cháy sáng cửa sổ/bầu trời, nâng chi tiết vùng tối, không bóng ma khi chuyển động) và xem trước HDR thời gian thực trên GPU OpenGL ES 3.0.
5. **Giao diện mượt chuẩn 60–120fps**:
   - Sửa lỗi khởi động lại `pointerInput` khi kéo vòng xoay (dùng `rememberUpdatedState`), thêm hiệu ứng lò xo (spring physics) cho nút chụp, icon xoay và đóng/mở vòng Pro.
