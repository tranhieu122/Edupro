export function browserRecognitionErrorMessage(code) {
    switch (code) {
        case 'not-allowed':
            return 'Trình duyệt đã chặn quyền micro. Hãy bấm biểu tượng ổ khóa trên thanh địa chỉ, cho phép micro và thử lại.';
        case 'service-not-allowed':
            return 'Quyền nhận dạng của trình duyệt đang bị tắt hoặc bị hạn chế. Kiểm tra quyền micro và dịch vụ giọng nói.';
        case 'audio-capture':
            return 'Không tìm thấy micro khả dụng. Hãy kiểm tra thiết bị micro mặc định trên hệ thống và quyền truy cập của trình duyệt.';
        case 'network':
            return 'Chrome cần kết nối mạng để nhận dạng. Hãy kiểm tra mạng rồi bấm Thử lại.';
        case 'no-speech':
            return 'Chưa nghe thấy giọng nói. Hãy nói rõ gần micro rồi bấm micro để thử lại.';
        case 'aborted':
            return 'Phiên nhận dạng giọng nói đã bị ngắt. Hãy bấm micro để thử lại.';
        case 'language-not-supported':
            return 'Trình duyệt không hỗ trợ ngôn ngữ đã chọn (mặc định là tiếng Việt). Hãy thử nhận dạng trên máy chủ.';
        default:
            return 'Nhận dạng giọng nói trên trình duyệt chưa hoàn tất. Hãy thử lại hoặc chuyển nguồn nhận dạng trong Cài đặt.';
    }
}

export function microphoneErrorMessage(error) {
    if (!error) return null;
    switch (error.name) {
        case 'NotAllowedError':
        case 'PermissionDeniedError':
            return 'Hãy cấp quyền micro ở biểu tượng bên cạnh thanh địa chỉ rồi bấm Thử lại.';
        case 'SecurityError':
            return 'Trình duyệt chặn micro do ngữ cảnh không an toàn (cần HTTPS hoặc http://localhost) hoặc chính sách Permissions-Policy.';
        case 'NotFoundError':
        case 'DevicesNotFoundError':
            return 'Không tìm thấy micro. Hãy cắm hoặc bật thiết bị thu âm mặc định rồi thử lại.';
        case 'NotReadableError':
        case 'TrackStartError':
            return 'Micro đang bị ứng dụng khác chiếm dụng hoặc không khởi động được. Hãy đóng ứng dụng đang dùng micro rồi thử lại.';
        case 'AbortError':
            return 'Yêu cầu khởi động micro bị gián đoạn. Hãy thử bấm micro lại.';
        case 'OverconstrainedError':
            return 'Thiết bị micro đã chọn không tương thích hoặc vừa bị ngắt kết nối. Hãy chọn lại micro mặc định trong Cài đặt.';
        default:
            if (error.code === 'INSECURE_CONTEXT') {
                return 'Micro chỉ hoạt động trên HTTPS hoặc http://localhost. Hãy mở EduRepo bằng localhost hoặc HTTPS.';
            }
            if (error.code === 'MEDIA_DEVICES_UNSUPPORTED') {
                return 'Trình duyệt hiện tại không hỗ trợ truy cập micro (navigator.mediaDevices). Hãy dùng Chrome hoặc Microsoft Edge.';
            }
            return null;
    }
}

export function ttsErrorMessage(code) {
    switch (code) {
        case 'not-allowed':
            return 'Trình duyệt chặn tự động phát âm thanh. Hãy bấm nút "Đọc trả lời" để nghe.';
        case 'audio-busy':
            return 'Thiết bị phát âm thanh đang bận. Hãy thử lại sau giây lát.';
        case 'language-unavailable':
        case 'voice-unavailable':
            return 'Trình duyệt chưa có giọng đọc cho ngôn ngữ này. Hãy chọn giọng khác trong mục “Giọng đọc và tốc độ” rồi thử lại.';
        case 'network':
            return 'Không tải được giọng đọc trực tuyến của trình duyệt. Hãy chọn giọng trên máy trong mục “Giọng đọc và tốc độ”.';
        case 'timeout':
            return 'Giọng đọc chưa phát âm thanh. Hãy chọn giọng khác rồi nhấn “Nghe thử”.';
        default:
            return 'Không đọc được câu trả lời trên thiết bị này.';
    }
}

export function backendErrorMessage(code) {
    switch (code) {
        case 'USER_BUSY':
            return 'Tài khoản đang có một phiên thu âm khác đang chạy (tab hoặc khung chat khác). Hãy dừng phiên kia rồi thử lại.';
        case 'SESSION_EXPIRED':
            return 'Phiên đăng nhập đã hết hạn. Hãy tải lại trang và đăng nhập lại để dùng Voice.';
        case 'RECORDING_TIMEOUT':
            return 'Đã đạt thời lượng thu âm tối đa. Hãy gửi câu hỏi hoặc bắt đầu lượt mới.';
        case 'AUDIO_IDLE_TIMEOUT':
            return 'Không nhận được dữ liệu âm thanh từ micro trong thời gian chờ. Hãy kiểm tra micro và thử lại.';
        case 'AUDIO_BACKPRESSURE':
            return 'Máy chủ đang xử lý âm thanh hơi chậm. Hãy thử lại hoặc chuyển sang nhận dạng trình duyệt.';
        case 'AUDIO_RATE_LIMIT':
            return 'Tốc độ gửi dữ liệu âm thanh vượt mức cho phép. Hãy thử lại sau giây lát.';
        case 'VOICE_BUSY':
            return 'Máy chủ nhận dạng giọng nói đang bận. Hãy thử lại sau giây lát hoặc chuyển sang nhận dạng trình duyệt.';
        case 'WHISPER_UNAVAILABLE':
            return 'Whisper Local tạm thời chưa sẵn sàng. Bạn có thể chuyển sang Vosk Local hoặc nhận dạng trình duyệt.';
        case 'NATIVE_UNAVAILABLE':
        case 'RECOGNITION_FAILED':
            return 'Bộ nhận dạng cục bộ tạm thời chưa xử lý được âm thanh. Bạn có thể thử lại hoặc chuyển sang nhận dạng trình duyệt.';
        case 'ALREADY_RECORDING':
            return 'Phiên thu âm đang chạy. Hãy dừng lượt hiện tại trước khi bắt đầu lượt mới.';
        default:
            return 'Nhận dạng giọng nói chưa hoàn tất. Hãy kiểm tra micro hoặc thử lại.';
    }
}

export function errorGuidanceForCode(code) {
    switch (code) {
        case 'NotAllowedError':
        case 'PermissionDeniedError':
        case 'service-not-allowed':
        case 'not-allowed':
            return 'Mở biểu tượng ổ khóa trên thanh địa chỉ → Quyền trang web → Bật Micro, sau đó nhấn Thử lại.';
        case 'NotFoundError':
        case 'DevicesNotFoundError':
        case 'audio-capture':
            return 'Kiểm tra tai nghe/micro đã cắm chắc và được chọn làm thiết bị đầu vào mặc định trong hệ điều hành.';
        case 'NotReadableError':
        case 'TrackStartError':
            return 'Đóng các ứng dụng họp trực tuyến hoặc ghi âm khác (Zoom, Teams, Discord, OBS) rồi thử lại.';
        case 'SESSION_EXPIRED':
        case 'HTTP_401':
        case 'HTTP_403':
            return 'Phiên đăng nhập không còn hiệu lực. Vui lòng đăng nhập lại để tiếp tục hỏi đáp cùng EduRepo AI.';
        case 'network':
            return 'Kết nối lại mạng rồi thử lại hoặc nhập câu hỏi bằng bàn phím.';
        case 'no-speech':
            return 'Nhấn micro và nói lại gần thiết bị thu.';
        case 'language-not-supported':
            return 'Dùng nhận dạng máy chủ hoặc nhập bằng bàn phím.';
        case 'MEDIA_DEVICES_UNSUPPORTED':
        case 'SPEECH_RECOGNITION_UNSUPPORTED':
        case 'AUDIO_INIT_FAILED':
            return 'Mở trang trong trình duyệt hỗ trợ micro hoặc nhập bằng bàn phím.';
        case 'TTS_UNSUPPORTED':
            return 'Thử trình duyệt có tính năng đọc văn bản hoặc xem câu trả lời trong khung chat.';
        case 'TTS_audio-busy':
        case 'TTS_not-allowed':
        case 'TTS_synthesis-failed':
            return 'Kiểm tra loa rồi bấm Thử lại để nghe câu trả lời.';
        case 'TTS_voice-unavailable':
        case 'TTS_language-unavailable':
        case 'NO_VI_VOICE':
            return 'Cài giọng tiếng Việt trong cài đặt giọng nói của thiết bị rồi tải lại trang.';
        case 'MODEL_MISSING':
        case 'MODEL_LOAD_FAILED':
        case 'BINARY_MISSING':
        case 'NATIVE_UNAVAILABLE':
            return 'Thử lại sau hoặc báo quản trị viên kiểm tra mô hình nhận dạng.';
        case 'OFFLINE':
        case 'WS_CLOSED':
        case 'WS_ERROR':
            return 'Kiểm tra kết nối mạng rồi thử lại hoặc nhập bằng bàn phím.';
        case 'TIMEOUT':
        case 'HTTP_504':
            return 'Hệ thống AI phản hồi chậm hơn dự kiến. Bạn có thể nhấn Thử lại hoặc rút gọn câu hỏi.';
        case 'SecurityError':
        case 'INSECURE_CONTEXT':
            return 'Truy cập EduRepo qua https:// hoặc http://localhost để trình duyệt cho phép truy cập micro.';
        default:
            return 'Thử lại hoặc nhập câu hỏi bằng bàn phím.';
    }
}

const messages = {
    MODEL_MISSING: 'Máy chủ chưa cài mô hình nhận dạng.',
    BINARY_MISSING: 'Máy chủ thiếu chương trình nhận dạng.',
    MODEL_LOAD_FAILED: 'Máy chủ không tải được mô hình nhận dạng.',
    NOT_LOADED: 'Mô hình nhận dạng chưa sẵn sàng.',
    DISABLED: 'Chức năng giọng nói đang tắt.',
    SPEECH_RECOGNITION_UNSUPPORTED: 'Trình duyệt không hỗ trợ nhận dạng giọng nói.',
    TTS_UNSUPPORTED: 'Trình duyệt không hỗ trợ đọc câu trả lời. Bạn vẫn có thể nhập bằng giọng nói.',
    NO_VI_VOICE: 'Không có giọng tiếng Việt. Sẽ dùng giọng mặc định của thiết bị.',
    AUDIO_INIT_FAILED: 'Trình duyệt không khởi tạo được bộ thu âm.',
    WS_ERROR: 'Không kết nối được máy chủ nhận dạng.',
    WS_CLOSED: 'Đã mất kết nối với máy chủ nhận dạng.',
    STATUS_FETCH_FAILED: 'Không kiểm tra được dịch vụ giọng nói.',
    TIMEOUT: 'Đã hết thời gian chờ nhận dạng.',
    OFFLINE: 'Thiết bị đang ngoại tuyến.'
};

export function voiceIssue(code) {
    const browserCodes = ['not-allowed', 'service-not-allowed', 'audio-capture', 'network',
        'no-speech', 'language-not-supported', 'aborted'];
    const message = microphoneErrorMessage({ name: code, code })
        || (browserCodes.includes(code) ? browserRecognitionErrorMessage(code) : null)
        || (Object.hasOwn(messages, code) ? messages[code] : backendErrorMessage(code));
    return { code, message, guidance: errorGuidanceForCode(code) };
}
