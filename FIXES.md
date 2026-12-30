# Các lỗi đã sửa (30/12/2026)

Đợt này sửa 53 lỗi tìm được khi review toàn bộ source: 19 lỗi nghiêm trọng/cao và 34 lỗi trung bình. Lỗi mức thấp và các đề xuất tối ưu tốc độ API chưa làm.

**Trước khi deploy, đọc mục [Việc cần làm khi deploy](#việc-cần-làm-khi-deploy).**

Mức độ: 🔴 nghiêm trọng, 🟠 cao, 🟡 trung bình. Lỗi có hai mã là cùng một lỗi được tìm thấy ở hai nơi.

## Đặt phòng (booking-service)

| Mã | Mức | Lỗi | Cách sửa |
|---|---|---|---|
| BOOK-01, INFRA-02 | 🔴 | Xác nhận thanh toán đến ngay sau khi hết hạn giữ chỗ thì tự khóa chính nó, treo request và cạn connection | Ghi trạng thái `EXPIRED` ngay trong transaction hiện tại, không mở transaction thứ hai |
| BOOK-02 | 🟠 | Lệnh hoàn tiền bị bỏ hẳn khi payment-service trả lỗi 4xx hoặc ngừng quá khoảng 3 giờ | Lỗi tạm thời thì thử lại không giới hạn; chỉ dừng với 400/404/409/422. Thêm API để admin xem và gửi lại |
| BOOK-03, INFRA-04 | 🟠 | Giữ connection DB trong lúc gọi service khác, nhiều khách checkout cùng lúc làm nghẽn pool | Tắt `open-in-view` |
| BOOK-04, INFRA-08 | 🟠 | Trang tìm kiếm của admin/host gửi quá 100 id một lần nên bị 400, kết quả rỗng | Chia lô 100 id; tra cứu lỗi thì trả 503 thay vì trả danh sách rỗng |
| BOOK-05 | 🟡 | Ghi chú admin quá dài làm hủy cưỡng bức hoặc quyết định hoàn tiền thất bại | Cắt nội dung cho vừa độ dài cột |
| BOOK-06, LIST-03 | 🟡 | Phạt tự động 7 ngày ghi đè lệnh đình chỉ dài hơn của admin | Lệnh tự động chỉ được kéo dài, không được rút ngắn thời hạn đình chỉ |
| BOOK-07 | 🟡 | Trang chuyến đi luôn báo "đang hoàn tiền" | Trả về trạng thái và số tiền hoàn thật |
| BOOK-08, INFRA-07 | 🟡 | Các file migration không bao giờ tự chạy, DB có thể thiếu ràng buộc chống trùng lịch | Thêm script `infrastructure/db/migrate.sh`; service kiểm tra ràng buộc này khi khởi động |

## Thanh toán và hoàn tiền (payment-service)

| Mã | Mức | Lỗi | Cách sửa |
|---|---|---|---|
| PAY-01 | 🟠 | Hai thao tác hoàn tiền đồng thời có thể hoàn hai lần | Khóa payment rồi mới đọc refund; thêm `version` cho refund |
| PAY-02 | 🟠 | Gọi VNPAY trước khi lưu refund, rollback thì mất dấu khoản đã hoàn | Lưu refund trước, gọi VNPAY ngoài transaction, rồi mới ghi kết quả |
| PAY-03 | 🟠 | Kết quả không rõ ràng bị ghi `FAILED` rồi tự gửi lại | Giữ `PROCESSING` để đối soát, không tự gửi lại |
| PAY-04 | 🟠 | Refund có thể kẹt `PROCESSING` mãi mãi | Sau 60 phút VNPAY vẫn không có giao dịch thì báo admin và cho phép xử lý tay |
| PAY-05 | 🟠 | Hoàn một phần thì host được trả dư do phí nền tảng bị chia theo tỷ lệ | Tính phí đúng theo chính sách hủy của booking-service |
| PAY-06 | 🟡 | Khách đã bị trừ tiền nhưng payment đã đóng thì không được hoàn và không ai được báo | Ghi nhận tiền, rồi xác nhận booking hoặc tự hoàn; trường hợp chưa rõ thì báo admin |
| PAY-07, INFRA-05 | 🟡 | Bấm thanh toán hai lần hoặc timeout gây lỗi 409 với chính chỗ mình đang giữ | Chuyển `Idempotency-Key` sang booking-service; gửi lại thì nhận đúng booking cũ |
| PAY-08 | 🟡 | Có thể trả đủ tiền cho host khi khoản hoàn cho khách đang lỗi | Giữ tiền của host tới khi khoản hoàn được xử lý xong |
| PAY-09 | 🟡 | Kafka ngừng làm treo request hoàn tiền và chi trả | Gửi Kafka ở luồng riêng, chờ tối đa 3 giây |

## Chỗ ở và tìm kiếm (listing-service)

| Mã | Mức | Lỗi | Cách sửa |
|---|---|---|---|
| LIST-01, INFRA-01 | 🟠 | Tìm theo ngày trả về rỗng hoặc thiếu khi có hơn 100 chỗ khớp | Kiểm tra lịch trống theo lô 100 |
| LIST-02 | 🟠 | Khoảng ngày không giới hạn có thể làm cạn bộ nhớ service | Giới hạn 366 đêm |
| INFRA-03 | 🟠 | Admin bỏ đình chỉ chỗ ở luôn bị 403 | Cho phép booking-service gọi API bỏ đình chỉ |
| LIST-04 | 🟡 | Sửa đồng thời làm mất trạng thái đình chỉ | Thêm `@Version` cho listing |
| LIST-05 | 🟡 | Thứ tự ảnh ngẫu nhiên, ảnh bìa không nằm đầu | Sắp xếp ảnh cố định |
| LIST-06 | 🟡 | Dò được địa chỉ và tọa độ đã ẩn qua bộ lọc tìm kiếm | Không tìm theo địa chỉ; tính khoảng cách bằng tọa độ đã làm tròn |
| LIST-07 | 🟡 | Tìm theo ngày bỏ qua số đêm tối thiểu/tối đa | Áp dụng cùng quy tắc với lúc đặt phòng |
| LIST-08 | 🟡 | Gỡ đình chỉ tự đăng cả chỗ ở mà host chưa đăng hoặc đã tắt | Khôi phục trạng thái trước khi bị đình chỉ |

## Tài khoản, đánh giá, gateway

| Mã | Mức | Lỗi | Cách sửa |
|---|---|---|---|
| USER-01 | 🟠 | Duyệt tài khoản nhận tiền xong nhưng cấp quyền HOST lỗi thì không thử lại được | Đưa về trạng thái chờ duyệt để duyệt lại |
| USER-02 | 🟡 | Đăng ký bị timeout để lại tài khoản Keycloak không có hồ sơ | Đăng ký lại đúng mật khẩu thì khôi phục được; đăng nhập thì tự tạo hồ sơ còn thiếu |
| USER-03 | 🟡 | Khóa host nhưng chỗ ở của họ vẫn hiển thị | Khóa thì ẩn các chỗ ở, mở khóa thì khôi phục |
| RATE-01 | 🟠 | Xóa được ảnh đánh giá của người khác bằng `publicId` giả | Lấy `publicId` từ URL ảnh, không tin giá trị client gửi |
| INFRA-06 | 🟡 | Lách giới hạn số lần đăng nhập/đăng ký bằng cách mã hóa ký tự trong URL | So khớp đường dẫn giống như gateway định tuyến |

## Thông báo và wishlist

| Mã | Mức | Lỗi | Cách sửa |
|---|---|---|---|
| NOTI-01 | 🟡 | Mất thông báo cho admin khi user-service gián đoạn | Thêm consumer đọc lại các event lỗi, thử tối đa 6 giờ |
| NOTI-02 | 🟡 | Gửi email có thể treo vô hạn hoặc gửi trùng | Đặt timeout SMTP; lưu các email đã gửi để không gửi lại |
| NOTI-03 | 🟡 | Mở từ 6 tab trở lên làm các tab liên tục ngắt và nối lại | Tab bị ngắt chỉ nối lại khi người dùng quay lại tab đó |
| NOTI-04 | 🟡 | Thông báo đình chỉ hiện ngày dạng mảng số | Hiện dạng `dd/MM/yyyy HH:mm` |
| NOTI-05 | 🟡 | Bỏ sót thông báo đến trong lúc nối lại | Nối xong mới tải lại danh sách |
| WISH-01 | 🟡 | DB cũ còn cột `is_default` làm tạo bộ sưu tập lỗi 500 | Chạy migration wishlist `V20261204_01` bằng script mới |

## Giao diện khách

| Mã | Mức | Lỗi | Cách sửa |
|---|---|---|---|
| WEB-01 | 🟠 | Trang chuyến đi tự tải lại khi làm mới token, mất nội dung đang nhập | Chỉ tải lại khi đổi người dùng |
| WEB-02 | 🟠 | Booking đã hủy luôn hiện là đã hoàn toàn bộ tiền | Hiện đúng trạng thái và số tiền hoàn |
| WEB-03 | 🟡 | Đổi ngày hoặc số khách sau khi tìm "Nearby" làm mất vị trí | Giữ tọa độ khi đổi bộ lọc |
| WEB-04 | 🟡 | Tìm Huế hoặc Hà Nội ra chỗ ở nơi khác | Các thành phố lớn được lọc theo địa điểm thay vì tìm chữ |
| WEB-05 | 🟡 | Bỏ qua số thú cưng đã chọn | Lọc chỗ cho phép thú cưng ngay ở backend |
| WEB-06 | 🟡 | Cho thanh toán khi giá đang hiện là giá cũ hoặc giá ước tính | Khóa nút thanh toán tới khi có giá đúng với ngày đã chọn |
| WEB-07 | 🟡 | Đăng nhập từ trang checkout bị đưa về trang chủ | Quay lại đúng trang checkout |
| WEB-08 | 🟡 | Lỗi mạng tạm thời làm người dùng bị đăng xuất | Thử lại; chỉ đăng xuất khi server từ chối phiên |
| WEB-09 | 🟡 | Hoàn tiền lỗi lại báo là chưa thanh toán | Báo đúng là đã thanh toán nhưng hoàn tiền chưa thành công |

## Giao diện host và admin

| Mã | Mức | Lỗi | Cách sửa |
|---|---|---|---|
| HOST-01 | 🟠 | Không vào được màn hình xử lý hoàn tiền lỗi | Mở lại trang `/admin/refunds`, thêm mục Refunds vào menu |
| HOST-02 | 🟠 | Trang Transactions chỉ tính trên 100 giao dịch mới nhất | Phân trang, tìm kiếm và tính tổng ở backend |
| HOST-03 | 🟠 | Host để yên quá 15 phút thì bị báo phải đăng nhập lại | Tự làm mới token trước khi chuyển hướng |
| HOST-04 | 🟡 | Chặn/mở một ngày tự đặt giới hạn tối đa 30 đêm | Bỏ giá trị mặc định 30; để trống là không giới hạn |
| HOST-05 | 🟡 | Hủy cưỡng bức mà để trống tiền hoàn thì lỗi 400 | Để trống hoặc 0 nghĩa là hủy không hoàn tiền |
| HOST-06 | 🟡 | Token admin hết hạn làm mất khiếu nại đang chọn và form đang nhập | Giữ nguyên màn hình khi làm mới token |
| HOST-07 | 🟡 | Tải nhiều ảnh dễ bị timeout | Tăng thời gian chờ lên 120 giây, tải 3 ảnh cùng lúc |
| HOST-08 | 🟡 | Dashboard trộn số liệu toàn thời gian với 40 booking gần nhất | Tách riêng; "Refund queue" đếm đúng khoản cần xử lý |

## API mới

| API | Dùng để |
|---|---|
| `GET /bookings/admin/refund-outbox` | Xem lệnh hoàn tiền chưa gửi được |
| `POST /bookings/admin/refund-outbox/{id}/retry` | Gửi lại một lệnh đã lỗi |
| `GET /payments/refunds/booking/{bookingId}/summary` | Trạng thái hoàn tiền của một booking |
| `GET /payments/admin/transactions/page` | Danh sách giao dịch có phân trang |
| `PATCH /listings/admin/hosts/{hostId}/blocked` | Ẩn/hiện chỗ ở của host bị khóa (user-service gọi) |

## Thay đổi về hành vi

- Tiền của host bị giữ khi booking còn khoản hoàn chưa xử lý xong.
- Hoàn một phần không mặc định trả lại phí dịch vụ; phần phí được trả theo chính sách hủy của booking-service.
- Trang giao dịch của admin tìm theo mã booking, mã giao dịch hoặc mã VNPAY, không còn tìm theo tên khách.
- Khóa hoặc mở khóa host trả lỗi 502 nếu tài khoản đã đổi trạng thái nhưng chưa cập nhật được chỗ ở. Thực hiện lại thao tác để thử lại.
- `open-in-view` phải giữ là `false` ở payment-service, vì luồng hoàn tiền phụ thuộc vào thiết lập này.

## Việc cần làm khi deploy

1. Sao lưu database, rồi chạy migration theo mục [Migration CSDL](README.md#migration-csdl-chạy-tay). Đợt này có 4 file mới:
   - booking `V20261230_11_booking_idempotency_and_refund_fee.sql`
   - payment `V20261230_01_refund_dispatch_tracking.sql`
   - listing `V20261230_01_listing_version_suspension_and_blocked_hosts.sql`
   - rating `V20261230_01_rating_photo_public_id_guard.sql`
2. Deploy tất cả backend cùng lúc, trước hoặc cùng với client.
3. Refund cũ đang kẹt `PROCESSING`: kiểm tra trên cổng VNPAY **trước khi** thử lại, để tránh hoàn hai lần.
4. Refund cũ đang `PENDING` không tự gửi đi, cần xử lý tay.
5. Xem `GET /bookings/admin/refund-outbox?status=FAILED` và gửi lại các lệnh cũ bị lỗi.
6. Khóa lại những host đã bị khóa trước đây để ẩn chỗ ở của họ.
7. Kiểm tra các chỗ ở có `max_nights = 30` (có thể do lỗi HOST-04) và các chỗ ở từng bị đình chỉ.

## Còn hạn chế

- WISH-01 và BOOK-08 chỉ hết lỗi sau khi chạy migration.
- Địa điểm ngoài danh sách thành phố lớn vẫn được tìm theo từ khóa (WEB-04).
- Bộ lọc "hủy miễn phí" chỉ lọc trong tối đa 100 kết quả đầu.
- Người bị khóa vẫn dùng được token đã cấp trong tối đa 15 phút.
- Gateway có timeout 15 giây, có thể ngắt lần tải ảnh chậm. Chỉnh bằng `GATEWAY_DOWNSTREAM_RESPONSE_TIMEOUT_SECONDS`.

## Kiểm thử

- Backend: 534 test ở 8 service có thay đổi, không lỗi.
- Client: 148/148 test đạt; TypeScript, lint và `next build` đạt.
- `biome format` còn báo 33 file sai định dạng, đều có từ trước đợt sửa này.
- **Chưa thử** với PostgreSQL, VNPAY, Keycloak thật và chưa kiểm tra trên trình duyệt.
