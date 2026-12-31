import { enumLabel } from "@/lib/labels";
import { CANCELLATION_POLICY_DETAILS } from "@/lib/cancellation-policy";

/**
 * Vietnamese for the English texts the services send (errors, notifications, default guide steps,
 * stored reasons). Translate only when showing: code that inspects a message needs the original.
 * Keys have no final full stop; texts with ids, amounts or names are in PATTERNS.
 */
const MESSAGES: Record<string, string> = {
  "Invalid request": "Yêu cầu không hợp lệ.",
  "Malformed or invalid request": "Yêu cầu không hợp lệ.",
  "Malformed or invalid request body": "Dữ liệu gửi lên không hợp lệ.",
  "Request validation failed": "Dữ liệu gửi lên không hợp lệ.",
  "Request failed": "Yêu cầu không thành công.",
  "Invalid message key": "Đã xảy ra lỗi. Vui lòng thử lại.",
  "Uncategorized error": "Đã xảy ra lỗi. Vui lòng thử lại.",
  "An unexpected error occurred":
    "Đã xảy ra lỗi ngoài ý muốn. Vui lòng thử lại sau.",
  "An unexpected error occurred. Please try again later":
    "Đã xảy ra lỗi ngoài ý muốn. Vui lòng thử lại sau.",
  "Internal Server Error": "Máy chủ gặp lỗi. Vui lòng thử lại sau.",
  "Network Error": "Không thể kết nối tới máy chủ. Vui lòng kiểm tra mạng.",
  "Temporary error": "Lỗi tạm thời. Vui lòng thử lại.",
  Unauthorized: "Vui lòng đăng nhập để tiếp tục.",
  Forbidden: "Bạn không có quyền thực hiện thao tác này.",
  "Not Found": "Không tìm thấy dữ liệu.",
  "Bad Request": "Yêu cầu không hợp lệ.",
  Conflict: "Dữ liệu đã thay đổi. Vui lòng tải lại trang và thử lại.",
  "Service Unavailable":
    "Dịch vụ tạm thời không khả dụng. Vui lòng thử lại sau.",
  "Too many requests. Please try again later":
    "Bạn thao tác quá nhanh. Vui lòng thử lại sau.",
  "Access token expired": "Phiên đăng nhập đã hết hạn.",
  "jwt expired": "Phiên đăng nhập đã hết hạn.",
  "Authentication is required": "Vui lòng đăng nhập để tiếp tục.",
  "Access denied": "Bạn không có quyền truy cập.",
  "You do not have permission to perform this action":
    "Bạn không có quyền thực hiện thao tác này.",
  "Admin role is required": "Cần quyền quản trị viên.",
  "Admin role required": "Cần quyền quản trị viên.",
  "Admin access required": "Cần quyền quản trị viên.",
  "Service or admin role required": "Cần quyền quản trị viên.",
  "Service or admin access required": "Cần quyền quản trị viên.",
  "A dependent service is currently unavailable. Please try again later":
    "Một dịch vụ liên quan tạm thời không khả dụng. Vui lòng thử lại sau.",
  "Resource not found": "Không tìm thấy dữ liệu.",
  "Request conflicts with current state":
    "Dữ liệu đã thay đổi. Vui lòng tải lại trang và thử lại.",
  "Request violates a data constraint": "Dữ liệu không hợp lệ hoặc bị trùng.",
  "Resource was modified concurrently. Please retry":
    "Dữ liệu vừa được thay đổi. Vui lòng thử lại.",
  "Resource was modified concurrently or violates a uniqueness constraint":
    "Dữ liệu vừa được thay đổi hoặc bị trùng. Vui lòng thử lại.",
  "Resource was modified concurrently or violates a uniqueness constraint. Please retry":
    "Dữ liệu vừa được thay đổi hoặc bị trùng. Vui lòng thử lại.",
  "The booking was modified or conflicts with an existing record. Please refresh and try again":
    "Lượt đặt phòng đã thay đổi hoặc bị trùng. Vui lòng tải lại trang và thử lại.",
  "This endpoint is reserved for an internal service":
    "Bạn không có quyền thực hiện thao tác này.",
  "Token subject is not a user id":
    "Phiên đăng nhập không hợp lệ. Vui lòng đăng nhập lại.",
  "checkOut must be after checkIn": "Ngày trả phòng phải sau ngày nhận phòng.",
  "Evidence URLs must use HTTPS": "URL bằng chứng phải dùng HTTPS.",
  "listingId and a valid check-in/check-out range are required":
    "Vui lòng chọn chỗ ở và khoảng ngày hợp lệ.",
  "Reservation not found": "Không tìm thấy lượt đặt phòng.",
  "Booking not found": "Không tìm thấy lượt đặt phòng.",
  "Guest and host names are unavailable. Please try again later":
    "Hiện không tải được tên khách và chủ nhà. Vui lòng thử lại sau.",
  "Guest names are unavailable. Please try again later":
    "Hiện không tải được tên khách. Vui lòng thử lại sau.",
  "Listing details are unavailable. Please try again later":
    "Hiện không tải được thông tin chỗ ở. Vui lòng thử lại sau.",
  "Check-out date must be after check-in date":
    "Ngày trả phòng phải sau ngày nhận phòng.",
  "Check-in date must be today or later":
    "Ngày nhận phòng phải từ hôm nay trở đi.",
  "Check-in date must be today or a future date":
    "Ngày nhận phòng phải từ hôm nay trở đi.",
  "Too many unpaid bookings. Complete or wait for them to expire first":
    "Bạn có quá nhiều lượt đặt phòng chưa thanh toán. Hãy thanh toán hoặc chờ chúng hết hạn.",
  "Idempotency-Key is too long": "Yêu cầu không hợp lệ. Vui lòng thử lại.",
  "Idempotency-Key was already used for a different booking":
    "Yêu cầu này đã được dùng cho lượt đặt phòng khác. Vui lòng thử lại.",
  "The booking created with this Idempotency-Key is no longer awaiting payment":
    "Lượt đặt phòng này không còn chờ thanh toán.",
  "Existing booking returned for the same idempotency key":
    "Lượt đặt phòng này đã được tạo trước đó.",
  "Booking created. Complete payment before it expires":
    "Đã tạo lượt đặt phòng. Hãy thanh toán trước khi hết hạn.",
  "Booking created. Continue payment on VNPAY Sandbox":
    "Đã tạo lượt đặt phòng. Tiếp tục thanh toán trên VNPAY Sandbox.",
  "Unable to verify listing availability for the selected dates":
    "Không thể kiểm tra lịch trống cho các ngày đã chọn.",
  "Listing is not available for the selected dates":
    "Chỗ ở không còn trống trong các ngày đã chọn.",
  "Listing is not available for selected dates":
    "Chỗ ở không còn trống trong các ngày đã chọn.",
  "Listing is no longer available for the selected dates":
    "Chỗ ở không còn trống trong các ngày đã chọn.",
  "Listing is not available for the requested dates":
    "Chỗ ở không còn trống trong các ngày đã chọn.",
  "Listing is available for the requested dates":
    "Chỗ ở còn trống trong các ngày đã chọn.",
  "Listing is partially available in this date range":
    "Chỗ ở chỉ còn trống một phần trong khoảng ngày này.",
  "Listing is not available for the full range, but some stay dates are available":
    "Chỗ ở không trống trọn khoảng ngày này nhưng vẫn còn một số ngày.",
  "No stay dates are available in the requested range":
    "Không còn ngày trống trong khoảng đã chọn.",
  "The host has blocked at least one date in this range":
    "Chủ nhà đã chặn ít nhất một ngày trong khoảng này.",
  "The selected stay is shorter than the listing minimum night rule":
    "Thời gian lưu trú ngắn hơn số đêm tối thiểu của chỗ ở.",
  "The selected stay is longer than the listing maximum night rule":
    "Thời gian lưu trú dài hơn số đêm tối đa của chỗ ở.",
  "The listing already has an active booking in this date range":
    "Chỗ ở đã có người đặt trong khoảng ngày này.",
  "Booking availability could not be verified at this time":
    "Hiện không thể kiểm tra lịch trống.",
  "Availability could not be verified right now. Please try again later":
    "Hiện không thể kiểm tra lịch trống. Vui lòng thử lại sau.",
  "Another booking is being processed for this listing. Please try again":
    "Chỗ ở này đang có lượt đặt phòng khác được xử lý. Vui lòng thử lại.",
  "Create booking transaction completed without a result":
    "Không thể tạo lượt đặt phòng. Vui lòng thử lại.",
  "Host cancellation transaction completed without a result":
    "Không thể hủy đặt phòng. Vui lòng thử lại.",
  "Host cancellation quote is required": "Cần có báo giá hủy phòng.",
  "Cancellation quote is required": "Cần có báo giá hủy phòng.",
  "Cancellation quote not found": "Không tìm thấy báo giá hủy phòng.",
  "Cancellation quote has already been used":
    "Báo giá hủy phòng này đã được sử dụng.",
  "Cancellation quote has expired": "Báo giá hủy phòng đã hết hạn.",
  "Stay lifecycle status is derived from scheduled check-in/check-out time":
    "Trạng thái lưu trú được tự động xác định theo giờ nhận phòng và trả phòng.",
  "Booking has expired before payment confirmation":
    "Lượt đặt phòng đã hết hạn trước khi thanh toán được xác nhận.",
  "Only a trusted service or administrator can update booking status":
    "Chỉ quản trị viên mới có thể cập nhật trạng thái đặt phòng.",
  "Listing not found": "Không tìm thấy chỗ ở.",
  "Listing already exists": "Chỗ ở đã tồn tại.",
  "Listing is suspended": "Chỗ ở đang bị đình chỉ.",
  "Listing is currently suspended": "Chỗ ở đang bị đình chỉ.",
  "Listing is not suspended": "Chỗ ở không bị đình chỉ.",
  "Listing is not active": "Chỗ ở hiện không hoạt động.",
  "Invalid listing status": "Trạng thái chỗ ở không hợp lệ.",
  "You do not have permission to access this listing":
    "Bạn không có quyền truy cập chỗ ở này.",
  "Cannot deactivate listing with active bookings":
    "Không thể tạm ngừng chỗ ở đang có lượt đặt phòng.",
  "This listing is currently unavailable": "Chỗ ở này hiện không khả dụng.",
  "Listing is suspended or awaiting approval; only an admin can change its status":
    "Chỗ ở đang bị đình chỉ hoặc chờ duyệt; chỉ quản trị viên mới có thể đổi trạng thái.",
  "Listing must have valid pricing, at least one photo, and house rules before activation":
    "Chỗ ở cần có giá hợp lệ, ít nhất một ảnh và nội quy nhà trước khi kích hoạt.",
  "Deactivate the listing before removing its required pricing, house rules, or last photo":
    "Hãy tạm ngừng chỗ ở trước khi xóa giá, nội quy nhà hoặc ảnh cuối cùng.",
  "The host account is blocked; unblock the host first":
    "Tài khoản chủ nhà đang bị chặn. Hãy bỏ chặn trước.",
  "Listing host is not payout eligible": "Chủ nhà chưa đủ điều kiện nhận tiền.",
  "Hosts cannot book their own listing":
    "Bạn không thể đặt chỗ ở của chính mình.",
  "Listing pricing is not configured": "Chỗ ở chưa được đặt giá.",
  "Listing capacity is not configured": "Chỗ ở chưa đặt số khách tối đa.",
  "At least one adult or child is required":
    "Cần ít nhất một người lớn hoặc trẻ em.",
  "Guest count exceeds listing capacity":
    "Số khách vượt quá sức chứa của chỗ ở.",
  "Children are not allowed for this listing":
    "Chỗ ở này không cho phép trẻ em.",
  "Children are not allowed at this listing":
    "Chỗ ở này không cho phép trẻ em.",
  "Pets are not allowed for this listing": "Chỗ ở này không cho phép thú cưng.",
  "Pets are not allowed at this listing": "Chỗ ở này không cho phép thú cưng.",
  "Listing price quote is unavailable":
    "Hiện không thể tính giá cho chỗ ở này.",
  "Listing price quote is inconsistent":
    "Giá của chỗ ở đã thay đổi. Vui lòng thử lại.",
  "Requested currency does not match listing pricing currency":
    "Loại tiền tệ không khớp với chỗ ở.",
  "Booking cannot be cancelled": "Không thể hủy lượt đặt phòng này.",
  "Reservation cannot be cancelled by host":
    "Chủ nhà không thể hủy lượt đặt phòng này.",
  "Guest cancellation is not available after check-in":
    "Không thể hủy sau khi đã nhận phòng.",
  "Host cancellation is not available after check-in":
    "Không thể hủy sau khi khách đã nhận phòng.",
  "Paid booking is required before cancellation":
    "Lượt đặt phòng cần được thanh toán trước khi hủy.",
  "Paid reservation is required before cancellation":
    "Lượt đặt phòng cần được thanh toán trước khi hủy.",
  "Booking has an active complaint escalated to admin":
    "Lượt đặt phòng đang có khiếu nại được quản trị viên xem xét.",
  "Reservation has an active complaint escalated to admin":
    "Lượt đặt phòng đang có khiếu nại được quản trị viên xem xét.",
  "You cannot manage reservations for this listing":
    "Bạn không thể quản lý đặt phòng của chỗ ở này.",
  "You cannot manage this reservation":
    "Bạn không thể quản lý lượt đặt phòng này.",
  "Not refundable": "Không được hoàn tiền",
  "This reservation is no longer eligible for automatic refund":
    "Lượt đặt phòng này không còn đủ điều kiện hoàn tiền tự động.",
  "Cancel before check-in to request a refund according to the host policy":
    "Hủy trước khi nhận phòng để được hoàn tiền theo chính sách của chủ nhà.",
  "Payment is still pending. Complete payment before the booking expires":
    "Đang chờ thanh toán. Hãy thanh toán trước khi lượt đặt phòng hết hạn.",
  "Refund eligibility depends on the host cancellation policy and trip timing":
    "Việc hoàn tiền phụ thuộc vào chính sách hủy của chủ nhà và thời điểm hủy.",
  "Confirm your arrival window": "Xác nhận khung giờ đến",
  "Use the listing address": "Đi theo địa chỉ chỗ ở",
  "Exact address will be shared after payment is confirmed":
    "Địa chỉ chính xác sẽ được chia sẻ sau khi xác nhận thanh toán.",
  "Check-in step": "Bước nhận phòng",
  "Follow the host's instructions for this step":
    "Làm theo hướng dẫn của chủ nhà ở bước này.",
  "Guest abandoned unpaid hold": "Khách hủy giữ chỗ khi chưa thanh toán",
  "Plans changed": "Thay đổi kế hoạch",
  "Found a better option": "Tìm được lựa chọn tốt hơn",
  "Personal emergency": "Việc khẩn cấp cá nhân",
  "Travel restrictions": "Hạn chế đi lại",
  "Accommodation issues": "Vấn đề về chỗ ở",
  Other: "Khác",
  "Host cancellation threshold reached for listing penalties":
    "Chủ nhà đã hủy quá số lần cho phép.",
  "Reservation was cancelled": "Lượt đặt phòng đã bị hủy.",
  "Payment expired": "Đã hết hạn thanh toán",
  "Booking already has an active complaint":
    "Lượt đặt phòng này đang có khiếu nại chưa xử lý xong.",
  "Complaint not found": "Không tìm thấy khiếu nại.",
  "Complaint is not waiting for host response":
    "Khiếu nại không ở trạng thái chờ chủ nhà phản hồi.",
  "Complaint is not open": "Khiếu nại không còn mở.",
  "Complaint cannot be escalated":
    "Không thể chuyển khiếu nại này lên quản trị viên.",
  "Complaint is not escalated to admin":
    "Khiếu nại chưa được chuyển lên quản trị viên.",
  "Complaint can be created only for checked-in bookings":
    "Chỉ có thể khiếu nại sau khi đã nhận phòng.",
  "Complaint window has expired": "Đã hết thời hạn gửi khiếu nại.",
  "Decision is not allowed for complaint type":
    "Quyết định này không áp dụng cho loại khiếu nại đã chọn.",
  "Partial refund must be greater than zero and less than total amount":
    "Số tiền hoàn một phần phải lớn hơn 0 và nhỏ hơn tổng tiền.",
  "Booking has already been fully refunded or queued for full refund":
    "Lượt đặt phòng đã được hoàn toàn bộ hoặc đang chờ hoàn toàn bộ.",
  "Admin can force cancel only confirmed or checked-in bookings":
    "Chỉ có thể buộc hủy lượt đặt phòng đã xác nhận hoặc đã nhận phòng.",
  "Refund amount cannot exceed total booking amount":
    "Số tiền hoàn không được vượt quá tổng tiền đặt phòng.",
  "Host penalty not found": "Không tìm thấy lượt phạt.",
  "Only active penalties can be waived":
    "Chỉ có thể miễn lượt phạt còn hiệu lực.",
  "Refund request not found": "Không tìm thấy yêu cầu hoàn tiền.",
  "Only failed refund requests can be retried":
    "Chỉ có thể gửi lại yêu cầu hoàn tiền thất bại.",
  "payment-service reported refund FAILED":
    "Hệ thống thanh toán báo hoàn tiền thất bại",
  "already existed in payment-service": "Đã có trong hệ thống thanh toán",
  "Amenity not found": "Không tìm thấy tiện nghi.",
  "Amenity already exists": "Tiện nghi đã tồn tại.",
  "Amenity already added to listing": "Chỗ ở đã có tiện nghi này.",
  "Amenity not found in listing": "Chỗ ở không có tiện nghi này.",
  "Invalid amenity category": "Nhóm tiện nghi không hợp lệ.",
  "Amenity name is required": "Vui lòng nhập tên tiện nghi.",
  "Amenity name is too long": "Tên tiện nghi quá dài.",
  "Amenity category is required": "Vui lòng chọn nhóm tiện nghi.",
  "Pricing not found": "Chưa có giá cho chỗ ở này.",
  "Invalid price range": "Khoảng giá không hợp lệ.",
  "Custom pricing not found": "Không tìm thấy giá tùy chỉnh.",
  "Custom pricing already exists for this date":
    "Ngày này đã có giá tùy chỉnh.",
  "Price is too low": "Giá quá thấp.",
  "Price is too high": "Giá quá cao.",
  "Photo not found": "Không tìm thấy ảnh.",
  "Photo upload failed": "Tải ảnh lên thất bại.",
  "Photo does not belong to this listing": "Ảnh không thuộc chỗ ở này.",
  "Maximum number of photos exceeded": "Đã vượt quá số ảnh tối đa.",
  "Photo delete failed": "Xóa ảnh thất bại.",
  "Availability not found": "Không tìm thấy lịch trống.",
  "Date is not available": "Ngày này không còn trống.",
  "Invalid date range": "Khoảng ngày không hợp lệ.",
  "Cannot set availability for past dates":
    "Không thể đặt lịch trống cho ngày đã qua.",
  "Date is already booked": "Ngày này đã có người đặt.",
  "House rules not found": "Chưa có nội quy nhà.",
  "Invalid check-in time": "Giờ nhận phòng không hợp lệ.",
  "Invalid check-out time": "Giờ trả phòng không hợp lệ.",
  "Access info not found": "Chưa có thông tin vào nhà.",
  "Title is required": "Vui lòng nhập tiêu đề.",
  "Title is too long": "Tiêu đề quá dài.",
  "Description is required": "Vui lòng nhập mô tả.",
  "Description is too long": "Mô tả quá dài.",
  "Property type is required": "Vui lòng chọn loại chỗ ở.",
  "Room type is required": "Vui lòng chọn hình thức cho thuê.",
  "Number of bedrooms is required": "Vui lòng nhập số phòng ngủ.",
  "Number of bedrooms must be at least 0": "Số phòng ngủ không được âm.",
  "Number of beds is required": "Vui lòng nhập số giường.",
  "Number of beds must be at least 1": "Cần ít nhất 1 giường.",
  "Number of bathrooms is required": "Vui lòng nhập số phòng tắm.",
  "Number of bathrooms must be at least 0.5":
    "Số phòng tắm phải từ 0,5 trở lên.",
  "Maximum guests is required": "Vui lòng nhập số khách tối đa.",
  "Maximum guests must be at least 1": "Số khách tối đa phải từ 1 trở lên.",
  "Address is required": "Vui lòng nhập địa chỉ.",
  "City is required": "Vui lòng nhập thành phố.",
  "City name is too long": "Tên thành phố quá dài.",
  "State name is too long": "Tên tỉnh/bang quá dài.",
  "Country is required": "Vui lòng nhập quốc gia.",
  "Country name is too long": "Tên quốc gia quá dài.",
  "Postal code is too long": "Mã bưu chính quá dài.",
  "Latitude is required": "Vui lòng nhập vĩ độ.",
  "Latitude must be between -90 and 90": "Vĩ độ phải từ -90 đến 90.",
  "Longitude is required": "Vui lòng nhập kinh độ.",
  "Longitude must be between -180 and 180": "Kinh độ phải từ -180 đến 180.",
  "Host ID is required": "Thiếu mã chủ nhà.",
  "Cancellation policy must be FLEXIBLE, MODERATE, or STRICT":
    "Chính sách hủy phải là Linh hoạt, Trung bình hoặc Nghiêm ngặt.",
  "Base price is required": "Vui lòng nhập giá cơ bản.",
  "Base price must be greater than 0": "Giá cơ bản phải lớn hơn 0.",
  "Currency code must be 3 characters": "Mã tiền tệ phải gồm 3 ký tự.",
  "Cleaning fee must be 0 or greater": "Phí dọn dẹp không được âm.",
  "Service fee must be between 0 and 100": "Phí dịch vụ phải từ 0 đến 100%.",
  "Weekend price must be greater than 0": "Giá cuối tuần phải lớn hơn 0.",
  "Weekly discount must be between 0 and 100":
    "Giảm giá theo tuần phải từ 0 đến 100%.",
  "Monthly discount must be between 0 and 100":
    "Giảm giá theo tháng phải từ 0 đến 100%.",
  "Date is required": "Vui lòng chọn ngày.",
  "Price is required": "Vui lòng nhập giá.",
  "Price must be greater than 0": "Giá phải lớn hơn 0.",
  "Availability status is required": "Vui lòng chọn trạng thái lịch trống.",
  "Minimum nights must be at least 1": "Số đêm tối thiểu phải từ 1 trở lên.",
  "Maximum nights must be at least 1": "Số đêm tối đa phải từ 1 trở lên.",
  "Check-in start time is required": "Vui lòng nhập giờ bắt đầu nhận phòng.",
  "Check-in end time is required": "Vui lòng nhập giờ kết thúc nhận phòng.",
  "Check-out time is required": "Vui lòng nhập giờ trả phòng.",
  "Photo URL is required": "Thiếu URL ảnh.",
  "Caption is too long": "Chú thích ảnh quá dài.",
  "Wi-Fi password is too long": "Mật khẩu wifi quá dài.",
  "Entry code is too long": "Mã vào cửa quá dài.",
  "Guide step title is too long": "Tiêu đề bước hướng dẫn quá dài.",
  "Image URL must be a valid HTTPS URL":
    "URL hình ảnh phải là URL HTTPS hợp lệ.",
  "Search keyword is too long": "Từ khóa tìm kiếm quá dài.",
  "Guest count is invalid": "Số khách không hợp lệ.",
  "Invalid coordinates or radius": "Tọa độ hoặc bán kính không hợp lệ.",
  "Notification not found": "Không tìm thấy thông báo.",
  "Refund amount is required": "Vui lòng nhập số tiền hoàn.",
  "Refund amount must be greater than 0": "Số tiền hoàn phải lớn hơn 0.",
  "Refund reason is required": "Vui lòng nhập lý do hoàn tiền.",
  "You can only access your own payment data":
    "Bạn chỉ có thể xem dữ liệu thanh toán của chính mình.",
  "Host payable not found": "Không tìm thấy khoản chi trả.",
  "Host payable is not ready for settlement":
    "Khoản chi trả chưa sẵn sàng quyết toán.",
  "Host payable has no remaining host earnings to settle":
    "Khoản chi trả không còn tiền để quyết toán.",
  "Booking could not be verified for payout settlement":
    "Không thể kiểm tra lượt đặt phòng để quyết toán.",
  "Cannot settle payout while booking has an open guest complaint":
    "Không thể quyết toán khi khiếu nại của khách chưa xử lý xong.",
  "Cannot settle payout while a guest refund is waiting to be sent":
    "Không thể quyết toán khi khoản hoàn tiền cho khách đang chờ gửi.",
  "Cannot settle payout while a guest refund is unresolved":
    "Không thể quyết toán khi khoản hoàn tiền cho khách chưa xử lý xong.",
  "Payment record not found for payout":
    "Không tìm thấy thanh toán của khoản chi trả này.",
  "Bank transaction reference is already in use":
    "Mã giao dịch ngân hàng đã được sử dụng.",
  "Only ADJUSTMENT_REQUIRED payables can be resolved":
    "Chỉ có thể xử lý khoản chi trả đang cần điều chỉnh.",
  "type must be PAYMENT, PAYOUT or REFUND": "Loại giao dịch không hợp lệ.",
  "Host does not have a verified payout account":
    "Chủ nhà chưa có tài khoản nhận tiền đã xác minh.",
  "VNPAY Sandbox checkout currently supports VND only":
    "VNPAY Sandbox hiện chỉ hỗ trợ thanh toán bằng VND.",
  "Concurrent duplicate checkout idempotency key":
    "Yêu cầu thanh toán bị trùng. Vui lòng thử lại.",
  "Payment not found": "Không tìm thấy thanh toán.",
  "Payment not found for booking":
    "Không tìm thấy thanh toán của lượt đặt phòng.",
  "This booking is not awaiting payment":
    "Lượt đặt phòng này không còn chờ thanh toán.",
  "The payment link for this booking has expired":
    "Liên kết thanh toán của lượt đặt phòng này đã hết hạn.",
  "Existing payment link returned for this booking":
    "Đã dùng lại liên kết thanh toán của lượt đặt phòng này.",
  "Existing checkout returned for the same idempotency key":
    "Yêu cầu thanh toán này đã được tạo trước đó.",
  "Payment failed on VNPAY": "Thanh toán VNPAY thất bại",
  "VNPAY payment failed": "Thanh toán VNPAY thất bại",
  "Payment needs verification": "Thanh toán cần được kiểm tra",
  "Invalid VNPAY checksum": "Dữ liệu trả về từ VNPAY không hợp lệ.",
  "Booking was cancelled by guest with no remaining host earnings":
    "Khách đã hủy và chủ nhà không còn thu nhập từ lượt đặt phòng này",
  "Payout held while a guest refund is unresolved":
    "Tạm giữ vì khoản hoàn tiền cho khách chưa xử lý xong",
  "Payout held while another refund is unresolved":
    "Tạm giữ vì còn khoản hoàn tiền khác chưa xử lý xong",
  "Payout held due to open guest complaint":
    "Tạm giữ vì khiếu nại của khách chưa xử lý xong",
  "Payout held while refund is in flight":
    "Tạm giữ vì đang hoàn tiền cho khách",
  "Payout held: a guest refund failed and is not resolved yet":
    "Tạm giữ vì khoản hoàn tiền cho khách thất bại và chưa xử lý xong",
  "No remaining host earnings after partial refund":
    "Không còn thu nhập sau khi hoàn một phần tiền",
  "Payment was fully refunded": "Thanh toán đã được hoàn toàn bộ",
  "Refund not found": "Không tìm thấy khoản hoàn tiền.",
  "Refund is still being processed by VNPAY and cannot be retried yet":
    "VNPAY vẫn đang xử lý khoản hoàn tiền nên chưa thể thử lại.",
  "Only FAILED refunds can be retried":
    "Chỉ có thể thử lại khoản hoàn tiền thất bại.",
  "Manual refund amount exceeds remaining refundable paid amount":
    "Số tiền hoàn thủ công vượt quá số tiền còn có thể hoàn.",
  "Refund amount exceeds remaining refundable paid amount":
    "Số tiền hoàn vượt quá số tiền còn có thể hoàn.",
  "VNPAY refund was rejected": "VNPAY từ chối hoàn tiền",
  "VNPAY refund failed": "Hoàn tiền qua VNPAY thất bại",
  "Refund needs manual action": "Hoàn tiền cần xử lý thủ công",
  "Completed payment transaction not found for booking":
    "Không tìm thấy giao dịch thanh toán hoàn tất của lượt đặt phòng.",
  "Refund provider is no longer supported":
    "Cổng hoàn tiền không còn được hỗ trợ.",
  "Refund already exists for business cause":
    "Khoản hoàn tiền cho lý do này đã tồn tại.",
  "Refund amount must be an exact minor-unit amount":
    "Số tiền hoàn có quá nhiều chữ số thập phân.",
  "Transaction not found": "Không tìm thấy giao dịch.",
  "VNPAY payment amount must be at least 5,000 VND":
    "Số tiền thanh toán qua VNPAY phải từ 5.000 VND trở lên.",
  "VNPAY is unreachable, refund was not sent":
    "Không kết nối được VNPAY nên chưa gửi hoàn tiền.",
  "VNPAY Sandbox is not configured": "VNPAY Sandbox chưa được cấu hình.",
  "Cannot sign VNPAY request": "Không thể ký yêu cầu gửi VNPAY.",
  "A review photo is already attached to another review":
    "Ảnh này đã được dùng trong đánh giá khác.",
  "Rating payload is required": "Thiếu nội dung đánh giá.",
  "bookingId is required": "Thiếu mã đặt phòng.",
  "bookingId is invalid": "Mã đặt phòng không hợp lệ.",
  "Invalid booking id": "Mã đặt phòng không hợp lệ.",
  "This booking is not eligible for review yet":
    "Lượt đặt phòng này chưa thể đánh giá.",
  "This booking has already been reviewed":
    "Lượt đặt phòng này đã được đánh giá.",
  "Review not found for this booking":
    "Chưa có đánh giá cho lượt đặt phòng này.",
  "Review photo URL is required": "Thiếu URL ảnh đánh giá.",
  "Review photo URL is too long": "URL ảnh đánh giá quá dài.",
  "Review photo URL must be a trusted Cloudinary image URL":
    "Ảnh đánh giá không hợp lệ. Vui lòng tải ảnh lên lại.",
  "Review content is required": "Vui lòng nhập nội dung đánh giá.",
  "Review content should be at least 10 characters":
    "Nội dung đánh giá phải có ít nhất 10 ký tự.",
  "Review content is too long": "Nội dung đánh giá quá dài.",
  "You cannot review this booking":
    "Bạn không thể đánh giá lượt đặt phòng này.",
  "You cannot modify this review": "Bạn không thể sửa đánh giá này.",
  "Booking service is unavailable":
    "Dịch vụ đặt phòng tạm thời không khả dụng.",
  "The account was blocked, but its listings could not be hidden. Block the user again to retry":
    "Đã chặn tài khoản nhưng chưa ẩn được chỗ ở. Hãy chặn lại để thử lại.",
  "The account was unblocked, but its listings could not be restored. Unblock the user again to retry":
    "Đã bỏ chặn tài khoản nhưng chưa khôi phục được chỗ ở. Hãy bỏ chặn lại để thử lại.",
  "Host or admin role is required to upload listing images":
    "Cần quyền chủ nhà hoặc quản trị viên để tải ảnh chỗ ở lên.",
  "Not authorized to delete uploaded images":
    "Bạn không có quyền xóa ảnh đã tải lên.",
  "Username must be between 4 and 50 characters":
    "Tên đăng nhập phải từ 4 đến 50 ký tự.",
  "Password must be between 8 and 128 characters":
    "Mật khẩu phải từ 8 đến 128 ký tự.",
  "Request was rejected by the identity provider":
    "Hệ thống xác thực đã từ chối yêu cầu.",
  "Invalid credentials or session expired":
    "Sai thông tin đăng nhập hoặc phiên đã hết hạn.",
  "Invalid user credentials": "Tên đăng nhập hoặc mật khẩu không đúng.",
  "An account with the same username or email already exists":
    "Tên đăng nhập hoặc email đã được sử dụng.",
  "Identity provider did not return Location header for created user":
    "Không thể tạo tài khoản. Vui lòng thử lại.",
  "Avatar file is required": "Vui lòng chọn ảnh đại diện.",
  "Image file is required": "Vui lòng chọn ảnh.",
  "Failed to upload avatar to Cloudinary": "Không thể tải ảnh đại diện lên.",
  "Failed to upload image to Cloudinary": "Không thể tải ảnh lên.",
  "Cloudinary upload did not return secure_url": "Không thể tải ảnh lên.",
  "Failed to delete image from Cloudinary": "Không thể xóa ảnh.",
  "Unsupported image upload folder": "Thư mục tải ảnh không được hỗ trợ.",
  "Unsupported image publicId folder": "Thư mục ảnh không được hỗ trợ.",
  "Image file must be no larger than 5MB": "Ảnh không được vượt quá 5 MB.",
  "Only JPG, PNG, and WebP images are supported":
    "Chỉ hỗ trợ ảnh JPG, PNG và WebP.",
  "Image content does not match its declared type":
    "Nội dung ảnh không đúng với định dạng của tệp.",
  "Failed to inspect uploaded image": "Không thể kiểm tra ảnh đã tải lên.",
  "You already have pending payout accounts awaiting verification":
    "Bạn đang có tài khoản nhận tiền chờ xác minh.",
  "User not found": "Không tìm thấy người dùng.",
  "Payout account not found": "Không tìm thấy tài khoản nhận tiền.",
  "Only VERIFIED payout accounts can be set as default":
    "Chỉ tài khoản đã xác minh mới có thể đặt làm mặc định.",
  "Hosts must keep at least one verified payout account. Verify another bank account before deactivating this one":
    "Bạn cần giữ ít nhất một tài khoản nhận tiền đã xác minh. Hãy xác minh tài khoản khác trước khi ngừng dùng tài khoản này.",
  "Only accounts pending verification can be verified":
    "Chỉ có thể xác minh tài khoản đang chờ xác minh.",
  "Only accounts pending verification can be rejected":
    "Chỉ có thể từ chối tài khoản đang chờ xác minh.",
  "Payout account verification transaction returned no result":
    "Không thể xác minh tài khoản nhận tiền. Vui lòng thử lại.",
  "Cannot encrypt payout account": "Không thể lưu tài khoản nhận tiền.",
  "Cannot decrypt payout account": "Không thể đọc tài khoản nhận tiền.",
  "Admin cannot block their own account":
    "Quản trị viên không thể chặn tài khoản của chính mình.",
  "keycloakUserId is required": "Thiếu mã người dùng.",
  "User profile updated": "Đã cập nhật hồ sơ.",
  "User profile fetched": "Đã tải hồ sơ.",
  "Avatar updated": "Đã cập nhật ảnh đại diện.",
  "Create successful": "Đăng ký thành công",
  "Login successful": "Đăng nhập thành công",
  "Wishlist collection not found": "Không tìm thấy bộ sưu tập.",
  "Wishlist item not found": "Không tìm thấy mục đã lưu.",
  "Wishlist collection name already exists": "Tên bộ sưu tập đã tồn tại.",
  "Item already exists in this collection": "Chỗ ở này đã có trong bộ sưu tập.",
  "You do not have permission to access this wishlist resource":
    "Bạn không có quyền truy cập bộ sưu tập này.",
  "Listing is not available to save": "Không thể lưu chỗ ở này.",
  "A user can have at most 50 wishlist collections":
    "Bạn chỉ có thể tạo tối đa 50 bộ sưu tập.",
  "A wishlist collection can contain at most 200 items":
    "Mỗi bộ sưu tập chỉ chứa tối đa 200 mục.",
  "Collection name is required": "Vui lòng nhập tên bộ sưu tập.",
  "Collection name is too long": "Tên bộ sưu tập quá dài.",
  "Listing ID is required": "Thiếu mã chỗ ở.",
  "Note is too long": "Ghi chú quá dài.",
  "Target category ID is required": "Vui lòng chọn bộ sưu tập.",
  "Listing service is temporarily unavailable":
    "Dịch vụ chỗ ở tạm thời không khả dụng.",
  "must not be blank": "Không được để trống.",
  "must not be empty": "Không được để trống.",
  "must not be null": "Không được để trống.",
  "must be a well-formed email address": "Email không đúng định dạng.",
  Notification: "Thông báo",
  "Booking request created": "Yêu cầu đặt phòng mới",
  "Booking confirmed": "Đã xác nhận đặt phòng",
  "Booking expired": "Đặt phòng đã hết hạn",
  "Guest checked in": "Khách đã nhận phòng",
  "Guest checked out": "Khách đã trả phòng",
  "Booking completed": "Lượt đặt phòng đã hoàn tất",
  "Guest cancelled booking": "Khách đã hủy đặt phòng",
  "Host cancelled booking": "Chủ nhà đã hủy đặt phòng",
  "Booking cancelled by admin": "Quản trị viên đã hủy đặt phòng",
  "Refund created": "Đã tạo khoản hoàn tiền",
  "Refund completed": "Đã hoàn tiền",
  "Refund requires attention": "Khoản hoàn tiền cần xử lý",
  "Host payout settled": "Đã chi trả cho chủ nhà",
  "New guest complaint": "Khiếu nại mới từ khách",
  "Host responded to complaint": "Chủ nhà đã phản hồi khiếu nại",
  "Complaint escalated to admin": "Khiếu nại đã chuyển lên quản trị viên",
  "Complaint resolved": "Khiếu nại đã được giải quyết",
  "Complaint rejected": "Khiếu nại bị từ chối",
  "Host cancellation penalty applied": "Đã ghi nhận lượt phạt hủy phòng",
  "Host cancellation penalty waived": "Đã miễn phạt hủy phòng",
  "New guest review": "Đánh giá mới từ khách",
  "A booking request has expired": "Một yêu cầu đặt phòng đã hết hạn.",
  "Your stay has been completed": "Kỳ nghỉ của bạn đã hoàn tất.",
  "A booking was cancelled by admin":
    "Một lượt đặt phòng đã bị quản trị viên hủy.",
  "You have a new notification": "Bạn có thông báo mới.",
};

const statusInSentence = (value: string) => enumLabel(value).toLowerCase();

const PATTERNS: Array<[RegExp, (groups: string[]) => string]> = [
  // Notifications
  [
    /^A booking request was created for listing (\S+?)\.?$/,
    ([id]) => `Có yêu cầu đặt phòng mới cho chỗ ở ${id}.`,
  ],
  [
    /^Your booking (\S+) has been confirmed\.?$/,
    ([id]) => `Lượt đặt phòng ${id} của bạn đã được xác nhận.`,
  ],
  [
    /^Check-in has been recorded for (\S+?)\.?$/,
    ([id]) => `Đã ghi nhận nhận phòng cho lượt đặt phòng ${id}.`,
  ],
  [
    /^Check-out has been recorded for (\S+?)\.?$/,
    ([id]) => `Đã ghi nhận trả phòng cho lượt đặt phòng ${id}.`,
  ],
  [
    /^A guest cancelled booking (\S+?)\.?$/,
    ([id]) => `Khách đã hủy lượt đặt phòng ${id}.`,
  ],
  [
    /^A host cancelled booking (\S+?)\.?$/,
    ([id]) => `Chủ nhà đã hủy lượt đặt phòng ${id}.`,
  ],
  [
    /^Refund (.*?) ?was created\.?$/,
    ([amount]) =>
      amount ? `Đã tạo khoản hoàn tiền ${amount}.` : "Đã tạo khoản hoàn tiền.",
  ],
  [
    /^Your refund of (.*?) ?for booking (\S+) has been completed\.?$/,
    ([amount, id]) =>
      `Đã hoàn ${amount || "tiền"} cho lượt đặt phòng ${id} của bạn.`,
  ],
  [
    /^Refund for booking (\S+) failed and requires admin follow-up\.?$/,
    ([id]) =>
      `Hoàn tiền cho lượt đặt phòng ${id} thất bại, cần quản trị viên xử lý.`,
  ],
  [
    /^Your payout(?: of (.+?))? for booking (\S+) has been settled\.?$/,
    ([amount, id]) =>
      `Bạn đã được chi trả${amount ? ` ${amount}` : ""} cho lượt đặt phòng ${id}.`,
  ],
  [
    /^A guest filed a complaint for booking (\S+?)\. Please respond within 24 hours\.?$/,
    ([id]) =>
      `Khách đã gửi khiếu nại về lượt đặt phòng ${id}. Vui lòng phản hồi trong vòng 24 giờ.`,
  ],
  [
    /^The host responded to your complaint for booking (\S+?)\.?$/,
    ([id]) => `Chủ nhà đã phản hồi khiếu nại của bạn về lượt đặt phòng ${id}.`,
  ],
  [
    /^Complaint for booking (\S+) has been escalated for admin review\.?$/,
    ([id]) =>
      `Khiếu nại về lượt đặt phòng ${id} đã được chuyển lên quản trị viên.`,
  ],
  [
    /^The complaint for booking (\S+) has been resolved\.?$/,
    ([id]) => `Khiếu nại về lượt đặt phòng ${id} đã được giải quyết.`,
  ],
  [
    /^The complaint for booking (\S+) was reviewed and rejected\.?$/,
    ([id]) =>
      `Khiếu nại về lượt đặt phòng ${id} đã được xem xét và bị từ chối.`,
  ],
  [
    /^A cancellation penalty \((\S+) pts\) was recorded for booking (\S+?)\.?$/,
    ([points, id]) =>
      `Đã ghi nhận lượt phạt hủy phòng (${points} điểm) cho lượt đặt phòng ${id}.`,
  ],
  [
    /^Your host penalty for booking (\S+) has been waived by admin\.?$/,
    ([id]) => `Quản trị viên đã miễn phạt cho bạn ở lượt đặt phòng ${id}.`,
  ],
  [
    /^A guest posted a new review for listing "([\s\S]*)"\.?$/,
    ([name]) => `Khách vừa đăng đánh giá mới cho chỗ ở "${name}".`,
  ],
  [
    /^Admin suspended "([\s\S]*?)"(?: until (\d{2}\/\d{2}\/\d{4} \d{2}:\d{2}))?\.?(?: Reason: ([\s\S]*))?$/,
    ([name, until, reason]) =>
      `Quản trị viên đã đình chỉ "${name}"${until ? ` đến ${until}` : ""}.${reason ? ` Lý do: ${translate(reason)}` : ""}`,
  ],
  [
    /^Admin restored "([\s\S]*?)"\.?(?: Note: ([\s\S]*))?$/,
    ([name, note]) =>
      `Quản trị viên đã khôi phục "${name}".${note ? ` Ghi chú: ${note}` : ""}`,
  ],
  [
    /^Admin suspended: ([\s\S]*)$/,
    ([name]) => `Quản trị viên đã đình chỉ: ${name}`,
  ],
  [
    /^Admin restored: ([\s\S]*)$/,
    ([name]) => `Quản trị viên đã khôi phục: ${name}`,
  ],
  [
    /^Booking (\S+) \/ listing (\S+) was updated\.?$/,
    ([booking, listing]) =>
      `Lượt đặt phòng ${booking} / chỗ ở ${listing} đã được cập nhật.`,
  ],
  // Default arrival guide. Hosts type their own steps too, so match only the generated times.
  [
    /^Check in from (\d{2}:\d{2}(?::\d{2})?|the host's check-in time)(?: to (\d{2}:\d{2}(?::\d{2})?))?\.$/,
    ([from, to]) =>
      `Nhận phòng từ ${from.startsWith("the") ? "giờ chủ nhà quy định" : from}${to ? ` đến ${to}` : ""}.`,
  ],
  // Cancellation policies
  [
    /^At least 24 hours before check-in: 100%/,
    () => CANCELLATION_POLICY_DETAILS.FLEXIBLE.rules.join(" "),
  ],
  [
    /^At least 5 days before check-in: 100%/,
    () => CANCELLATION_POLICY_DETAILS.MODERATE.rules.join(" "),
  ],
  [
    /^At least 7 days before check-in: 50%/,
    () => CANCELLATION_POLICY_DETAILS.STRICT.rules.join(" "),
  ],
  // Reasons stored with a booking
  [
    /^Host cancellation: ([A-Z_]+)([\s\S]*)$/,
    ([code, note]) => `Chủ nhà hủy: ${enumLabel(code)}${note}`,
  ],
  [
    /^Admin complaint full refund: ([\s\S]*)$/,
    ([note]) => `Quản trị viên hoàn tiền toàn bộ theo khiếu nại: ${note}`,
  ],
  [
    /^Admin complaint decision: ([\s\S]*)$/,
    ([note]) => `Quyết định của quản trị viên về khiếu nại: ${note}`,
  ],
  [
    /^Admin force cancellation: ([\s\S]*)$/,
    ([note]) => `Quản trị viên buộc hủy: ${note}`,
  ],
  [
    /^Income for booking #(\S+)$/,
    ([id]) => `Thu nhập từ lượt đặt phòng #${id}`,
  ],
  [
    /^Payout for booking #(\S+)$/,
    ([id]) => `Chi trả cho lượt đặt phòng #${id}`,
  ],
  // Errors
  [
    /^Invalid booking transition from (\S+) to (\S+)$/,
    ([from, to]) =>
      `Không thể chuyển trạng thái đặt phòng từ "${enumLabel(from)}" sang "${enumLabel(to)}".`,
  ],
  [
    /^Reservation management cannot set system-owned status: (\S+)$/,
    ([value]) => `Không thể tự đặt trạng thái "${enumLabel(value)}".`,
  ],
  [
    /^Requested refund exceeds remaining refundable booking amount \((.+)\)$/,
    ([amount]) => `Số tiền hoàn vượt quá số tiền còn có thể hoàn (${amount}).`,
  ],
  [
    /^Refund amount has more decimals than (\S+) allows$/,
    ([currency]) =>
      `Số tiền hoàn có quá nhiều chữ số thập phân đối với ${currency}.`,
  ],
  [
    /^(?:Check-out date must be after check-in date and the )?stay must not exceed (\d+) nights\.?$/,
    ([nights]) =>
      `Ngày trả phòng phải sau ngày nhận phòng và không quá ${nights} đêm.`,
  ],
  [
    /^A review can include up to (\d+) photos\.?$/,
    ([count]) => `Mỗi đánh giá có tối đa ${count} ảnh.`,
  ],
  [/^Rating not found with id: .+$/, () => "Không tìm thấy đánh giá."],
  [/^\w+ must be between 1 and 5\.?$/, () => "Điểm đánh giá phải từ 1 đến 5."],
  [
    /^User must be at least (\S+) years old$/,
    ([age]) => `Bạn phải từ ${age} tuổi trở lên.`,
  ],
  [
    /^Host payout account is not VERIFIED \(status=(\w+)\)$/,
    ([value]) =>
      `Tài khoản nhận tiền của chủ nhà chưa được xác minh (${statusInSentence(value)}).`,
  ],
  [
    /^Booking status is not eligible for payout settlement: (\w+)$/,
    ([value]) =>
      `Không thể quyết toán khi lượt đặt phòng ở trạng thái "${enumLabel(value)}".`,
  ],
  [
    /^Payment status is not eligible for payout settlement: (\w+)$/,
    ([value]) =>
      `Không thể quyết toán khi thanh toán ở trạng thái "${enumLabel(value)}".`,
  ],
  [
    /^Unsupported status for this transaction type: (.+)$/,
    ([value]) => `Trạng thái không áp dụng cho loại giao dịch này: ${value}.`,
  ],
  [
    /^Request failed with status code (\d+)$/,
    ([code]) => `Yêu cầu không thành công (mã lỗi ${code}).`,
  ],
  [
    /^timeout of \d+ms exceeded$/,
    () => "Máy chủ phản hồi quá lâu. Vui lòng thử lại.",
  ],
  // Payout and refund failure reasons
  [
    /^VNPAY may have charged the guest but did not confirm the payment \((.*)\)\. Check the VNPAY portal\.?$/,
    ([detail]) =>
      `VNPAY có thể đã trừ tiền của khách nhưng chưa xác nhận thanh toán (${detail}). Hãy kiểm tra cổng VNPAY.`,
  ],
  [
    /^Booking is not (?:payable|ready for payout): (\w+)$/,
    ([value]) => `Chưa thể chi trả, đặt phòng: ${statusInSentence(value)}`,
  ],
  [
    /^Payment is not (?:payable|ready for payout): (\w+)$/,
    ([value]) => `Chưa thể chi trả, thanh toán: ${statusInSentence(value)}`,
  ],
  [
    /^VNPAY refund rejected: ([\s\S]*)$/,
    ([detail]) => `VNPAY từ chối hoàn tiền: ${detail}`,
  ],
  [
    /^VNPAY refund answered ([\s\S]*)$/,
    ([detail]) => `VNPAY trả lời yêu cầu hoàn tiền: ${detail}`,
  ],
  [
    /^VNPAY refund was not sent: ([\s\S]*)$/,
    ([detail]) => `Chưa gửi được hoàn tiền tới VNPAY: ${detail}`,
  ],
  [
    /^Pending reconciliation, VNPAY outcome unknown: ([\s\S]*)$/,
    ([detail]) =>
      `Đang chờ đối soát, chưa rõ kết quả từ VNPAY: ${translate(detail)}`,
  ],
  [
    /^Manual action required: VNPAY shows no such refund more than (\d+) minutes after it was sent\. [\s\S]*$/,
    ([minutes]) =>
      `Cần xử lý thủ công: VNPAY không ghi nhận khoản hoàn tiền này sau hơn ${minutes} phút. Hãy kiểm tra cổng VNPAY rồi thử lại hoặc đánh dấu hoàn tất.`,
  ],
  [
    /^handed over to payment-service as FAILED: ([\s\S]*)$/,
    ([detail]) =>
      `Đã chuyển sang hệ thống thanh toán ở trạng thái thất bại: ${translate(detail)}`,
  ],
  [
    /^no service token: ([\s\S]*)$/,
    ([detail]) => `Không lấy được mã truy cập nội bộ: ${detail}`,
  ],
];

/** "guests: must not be null; dates: ..." as built by the validation handlers. */
const FIELD_ERROR = /^[a-z][\w.[\]]*: (.+)$/;

function translate(text: string): string {
  const key = text.trim().replace(/\.$/, "");
  if (Object.hasOwn(MESSAGES, key)) return MESSAGES[key];

  for (const [pattern, build] of PATTERNS) {
    const match = pattern.exec(text.trim());
    if (match) return build(match.slice(1));
  }

  // Drop the field name only when its message is known: people also type "word: text".
  const parts = text.split("; ").map((part) => {
    const field = FIELD_ERROR.exec(part)?.[1];
    const translated = field && translate(field);
    return translated && translated !== field ? translated : null;
  });
  return parts.every((part) => part !== null)
    ? [...new Set(parts)].join(" ")
    : text;
}

/** Vietnamese text for a message sent by a service; an unknown one is returned unchanged. */
export function backendMessage(message: string): string;
export function backendMessage(message?: string | null): string | undefined;
export function backendMessage(message?: string | null) {
  // Callers read untyped error bodies, where the message may be anything.
  return typeof message === "string" && message.trim()
    ? translate(message)
    : undefined;
}
