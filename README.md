<div align="center">

<img src="docs/images/logo.png" width="112" alt="Hongguo VN logo">

# Hongguo VN (Android)

**Ứng dụng xem phim ngắn Hongguo (红果短剧) bản Việt hóa kèm phụ đề tiếng Việt bằng AI (nạp mọi API LLM).**

Fork từ [OOIUa/hongguo-android](https://github.com/OOIUa/hongguo-android) · Nhánh nền: `feat/vi-llm-sub` · Nhánh hiện tại: `feat/screen-translate-mvp` · Kotlin + Jetpack Compose + Media3

[中文原版 README](README.zh-CN.md) · [Tính năng](#tính-năng-chính) · [Kiến trúc SubEngine](#kiến-trúc-module-subengine) · [Dịch khung hình](#dịch-khung-hình-tại-chỗ-screentranslate) · [Cấu hình API](#hướng-dẫn-cấu-hình-api) · [Chi phí ước tính](#chi-phí-api-ước-tính) · [Build & Test](#build--kiểm-thử) · [Đối chiếu & Đồng bộ Upstream](#quy-trình-đồng-bộ-upstream)

</div>

---

## Tính năng chính

- **Phụ đề tiếng Việt tích hợp trực tiếp trong Player (không cần quyền vẽ đè `SYSTEM_ALERT_WINDOW`)**:
  - Đồng bộ trực tiếp với `ExoPlayer.currentPosition` (cập nhật ngay lập tức khi tua, hỗ trợ 1.5x/2x và lời thoại chồng lời).
  - Dải nền đen bán trong suốt che hardsub tiếng Trung, **kéo thả trực tiếp khung phụ đề lên/xuống** ngay trên màn hình phát và tự lưu vị trí.
  - Tùy chỉnh cỡ chữ, độ mờ nền, bật/tắt độc lập mà không làm gián đoạn video.
- **Nạp mọi mô hình ASR & LLM (BYOK — Bring Your Own Key)**:
  - **ASR (Nghe tiếng Trung + Timestamp)**: Chuẩn OpenAI-compatible `/audio/transcriptions` (`verbose_json` + segment timestamps), có preset sẵn cho **Groq Whisper (`whisper-large-v3-turbo`)** và **OpenAI (`whisper-1`)**.
  - **LLM (Dịch Trung → Việt theo batch kèm ngữ cảnh)**: Hỗ trợ cả 3 giao thức **OpenAI-compatible** (OpenAI, DeepSeek, Qwen, OpenRouter, Ollama/vLLM...), **Google Gemini**, và **Anthropic Claude**.
- **Cache 2 tầng cục bộ (`SubtitleCache/`)**:
  - Tách riêng **Tier 1 (`source.json` — ASR)** và **Tier 2 (`translated_vi.json` — Bản dịch)** + `metadata.json`.
  - Đổi model LLM hoặc prompt **không** phải chạy lại ASR; xem lại tập đã dịch tốn **0 token**; mất mạng giữa chừng vẫn giữ lại tiến độ `PARTIAL` để dịch tiếp các batch còn thiếu.
- **Dịch Tiêu đề & Mô tả phim có nút On/Off + Cache**:
  - Bật/tắt **`Dịch Việt`** ngay ở trang Chi tiết phim và bảng Thông tin phim trong Player, cache vĩnh viễn theo `seriesId`.
- **Dịch khung hình tại chỗ (`screentranslate/`)**:
  - **Bóng nổi trong ứng dụng** (không dùng `SYSTEM_ALERT_WINDOW`, không cần bật `AccessibilityService`, không dùng `MediaProjection`/OCR), tự ẩn khi mở trình phát video toàn màn hình.
  - Kéo-thả 1:1 mượt, tự hít mép trái/phải và lưu vị trí (`SharedPreferences`), **tự thu gọn sau 3 giây** thành tab mép mỏng (`26.dp × 54.dp`) kèm `systemGestureExclusion()` để không bị cử chỉ Back cạnh màn hình chiếm quyền.
  - Quét chữ tiếng Trung theo yêu cầu (on-demand), dùng chung LLM API Key của `:subengine`, gửi batch JSON kèm cache cục bộ có versioning (không lưu tọa độ), hiển thị chip dịch đè theo tọa độ + **Danh sách dịch khung hình** (Fallback Panel hỗ trợ **Quét lại** & **Xóa cache**).
  - Thiết kế fail-open: lỗi quét/API/thiếu key không bao giờ làm crash hay chặn khởi động, đăng nhập hoặc phát video.
- **Việt hóa giao diện ứng dụng & tách updater của bản fork**:
  - Việt hóa đầy đủ chuỗi UI tĩnh trên **Mobile & TV**: 4 tab chính (`Trang chủ`, `Khám phá`, `Tủ phim`, `Của tôi`), chi tiết phim, lịch phim mới, bảng xếp hạng, trình phát, đạn mạc, bình luận/đánh giá, tài khoản và toàn bộ cài đặt.
  - Tách bộ kiểm tra cập nhật khỏi repo upstream sang `dangtrandang/hongguo-android` và tắt tự động kiểm tra cập nhật mặc định.

---

## Kiến trúc module `:subengine`

Toàn bộ logic phụ đề được tách thành Gradle module độc lập **`:subengine`** để không phá vỡ mã nguồn gốc của `hongguo-android` và giảm thiểu xung đột khi cập nhật từ upstream:

```text
Hongguo Player (Media3 / ProgressiveMedia.Session)
        │  mượn MediaInputLease (retain/release đúng vòng đời)
        ▼
1. AndroidAudioExtractor  ──▶ Demux trực tiếp track audio (.m4a/AAC) qua MediaExtractor + MediaMuxer
        │                     (không giải mã video, không cần FFmpeg, dùng chung cache 256KB với ExoPlayer)
        ▼
2. SpeechToTextEngine     ──▶ OpenAiCompatibleAsrEngine (Groq / OpenAI verbose_json + segment timestamps)
        │                     (lưu Tier 1 cache: source.json)
        ▼
3. SegmentProcessor       ──▶ Lọc trùng, chia câu theo dấu câu bảo toàn tổng thời gian,
        │                     sanitize timestamp có báo cáo thay đổi, gán ID bất biến (s001, s002...)
        ▼
4. BatchTranslation       ──▶ LlmTranslator (OpenAI / Gemini / Claude) dịch theo batch 20–40 câu
        │                     TranslationValidator giữ phần hợp lệ khi PartialValid, chỉ retry retryIds
        │                     (lưu Tier 2 cache: translated_vi.json — hỗ trợ PARTIAL -> READY)
        ▼
5. VietnameseSubtitleOverlay  ──▶ Render trực tiếp trong EpisodePlayerScreen, kéo thả che hardsub Trung
```

### Cấu trúc thư mục `:subengine`
- `subengine/src/main/java/com/hongguo/subengine/`
  - `model/`: `SubtitleSegment`, `SubtitleTrack` (hỗ trợ overlap), `TranslationResult`
  - `extraction/`: `MediaInputLease`, `RandomAccessMediaReader`, `AndroidAudioExtractor`, `LeaseMediaDataSource`, `FileMediaInputLease`
  - `asr/`: `AsrContracts`, `OpenAiCompatibleAsrEngine`
  - `processing/`: `DefaultSegmentProcessor`, `DefaultSentenceSplitter`, `DefaultTimestampValidator`
  - `translation/`: `DefaultTranslationPrompt`, `MultiFormatTranslationProvider`, `DefaultLlmTranslator`, `TranslationJsonParser`, `DefaultTranslationValidator`
  - `context/`: `SeriesContext`, `CharacterMemory`, `Glossary`
  - `data/`: `AsrCacheKey`, `TranslationCacheKey`, `DefaultEpisodeFingerprint`, `LocalFileSubtitleCache`, `DefaultSubtitleRepository`
  - `pipeline/`: `BatchSubtitlePipeline`, `BatchTranslationCoordinator`, `DefaultTaskScheduler`
- `app/src/main/java/com/hongguo/android/subtitle/`: Cầu nối gọn nhẹ giữa `:app` và `:subengine` (`ProgressiveSessionMediaInputLease`, `SubtitleController`, `SubtitleSettingsStore`, `DramaMetadataTranslator`, `VietnameseSubtitleOverlay`, `SubtitleSettingsDialog`).

---

## Dịch khung hình tại chỗ (ScreenTranslate)

Package `app/src/main/java/com/hongguo/android/screentranslate/` được thiết kế độc lập để dịch các nhãn/thông báo tiếng Trung còn sót hoặc nội dung mới từ upstream trong `MainActivity` mà không cần sửa từng màn hình:

```text
ScreenTranslationHost (bọc gốc trong MainActivity, tự ẩn khi vào player fullscreen)
        │
        ├── FloatingBubble (kéo 1:1, hít mép trái/phải, lưu vị trí, tự thu gọn sau 3s, systemGestureExclusion)
        ├── ScreenScanner (interface tách rời)
        │     ├── AccessibilityNodeProviderScanner (ưu tiên node.text, bỏ qua contentDescription mặc định)
        │     ├── NodeFilter (lọc node hiển thị, chứa CJK, bỏ trùng tuyệt đối, giới hạn batch)
        │     └── BoundsNormalizer (tính bounds tương đối host, đánh dấu node chồng lấn/nhỏ)
        ├── ScreenTranslationManager (batch JSON + tái dùng MultiFormatTranslationProvider của :subengine)
        │     └── UiTranslationCache (LRU trên đĩa, khóa theo prompt version + model, không lưu tọa độ)
        └── TranslationOverlay + FallbackPanel (chip dịch đè có thể chạm + bảng danh sách, Quét lại, Xóa cache)
```

### 3 nguyên tắc thiết kế cốt lõi
1. **Không polling Accessibility chạy nền**: chỉ bật `setQueryFromAppProcessEnabled` đúng lúc người dùng bấm dịch, quét xong thì tắt ngay trong `finally`.
2. **Chống request trùng & kết quả cũ**: bảo vệ bằng `scanId`/`generation` và hủy request cũ khi người dùng bấm liên tục hoặc chuyển màn hình.
3. **Cache thuần ngôn ngữ**: `UiTranslationCache` chỉ lưu cặp chuỗi nguồn → bản dịch theo phiên bản prompt & model; mỗi lần quét luôn lấy tọa độ mới.

### Phạm vi tương thích & MVP

| Hạng mục | Trạng thái |
|---|---|
| Compose UI trong `MainActivity` trên **Android 16 (API 36)** | Đã kiểm chứng thực tế trên thiết bị (`accessibility_enabled=0`) |
| **Android 14–15 (API 34–35)** | Giữ cùng đường quét `AccessibilityNodeProvider`, **chưa kiểm thử trên thiết bị thật** |
| **Android 8–13 (API 26–33)** | Giữ interface `ScreenScanner`, fail-open kèm thông báo chưa hỗ trợ |
| Dialog / AlertDialog, Popup / DropdownMenu, ModalBottomSheet | Ngoài phạm vi MVP |
| WebView, Canvas / custom drawing | Ngoài phạm vi MVP |

---

## Hướng dẫn cấu hình API

1. Mở bất kỳ tập phim nào trong ứng dụng.
2. Bấm nút **Thêm (`⋯`)** ở góc trên phải màn hình phát → chọn **Phụ đề Việt (AI) · Cài đặt**.
3. Bật **Phụ đề tiếng Việt (AI)**:
   - **Mục 1 (ASR)**: Chọn preset **Groq Turbo** (`whisper-large-v3-turbo`) hoặc **OpenAI Whisper** (`whisper-1`), dán API Key.
   - **Mục 2 (LLM)**: Chọn preset **OpenAI**, **DeepSeek**, **Gemini**, hoặc **Claude** (hoặc tự điền Base URL OpenAI-compatible bất kỳ), dán API Key.
4. Bấm **Lưu** (hoặc **Dịch lại tập này**).
5. Khi phụ đề hiện lên, **chạm và kéo trực tiếp khung phụ đề lên/xuống** để đặt che khớp dòng chữ Trung gốc.

---

## Chi phí API ước tính

Với phim ngắn Hongguo (~2 phút/tập, ~30–50 câu thoại):

| Thành phần | Gợi ý tiết kiệm nhất | Ước tính / 1 tập (2 phút) | Ước tính / cả bộ 80 tập (~2.5 giờ) |
|---|---|---|---|
| **ASR** | Groq `whisper-large-v3-turbo` | ~\$0.0013 (~35 VNĐ) · *có Free Tier* | ~\$0.10 (~2.500 VNĐ) |
| **LLM** | DeepSeek / Gemini Flash / GPT-4o-mini | ~\$0.001–\$0.002 (~25–50 VNĐ) | ~\$0.08–\$0.15 (~2.000–4.000 VNĐ) |
| **Tiêu đề + Mô tả** | Chính LLM đang nạp | ~3 VNĐ / cả bộ (cache vĩnh viễn) | ~3 VNĐ |
| **Tổng** | Groq + DeepSeek/Gemini/GPT-4o-mini | **~60–85 VNĐ / tập** *(hoặc 0đ trong Free Tier)* | **~5.000–6.500 VNĐ / bộ 80 tập** |

---

## Build & Kiểm thử

Yêu cầu: **JDK 17**, **Android SDK (API 36)**, Gradle Wrapper đi kèm (`8.13`).

```powershell
# Chạy toàn bộ unit tests (38 tests :subengine + 638 tests :app = 676 tests)
.\gradlew.bat :subengine:testDebugUnitTest :app:testDebugUnitTest --no-daemon

# Build Debug APK
.\gradlew.bat :app:assembleDebug --no-daemon

# Cài lên thiết bị Android qua ADB
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

---

## Quy trình đồng bộ Upstream

Repo giữ `main` sạch theo [OOIUa/hongguo-android](https://github.com/OOIUa/hongguo-android) (mốc base ban đầu: `d7feeeb` — v0.9.1) và tách riêng toàn bộ phát triển trên `feat/vi-llm-sub`.

### Bảng đối chiếu phạm vi thay đổi so với Upstream

| Thành phần | Phạm vi chạm vào Upstream | Ghi chú khi sync Upstream |
|---|---|---|
| `:subengine/` | Thêm mới hoàn toàn (0% conflict) | Giữ nguyên, chạy `:subengine:testDebugUnitTest` để kiểm chứng |
| `app/.../subtitle/` | Thêm mới hoàn toàn (0% conflict) | Nếu upstream đổi `ProgressiveMedia.Session`, chỉ sửa `ProgressiveSessionMediaInputLease.kt` |
| `app/.../screentranslate/` | Thêm mới hoàn toàn (0% conflict) | Module dịch khung hình độc lập, không phụ thuộc các màn hình upstream |
| `MainActivity.kt` | Hook tối thiểu (+8 dòng) | Bọc root `Box(Modifier.fillMaxSize())` trong `ScreenTranslationHost` |
| `com/hongguo/api/**`, `VideoPlayer.kt`, `ProgressiveVideoDataSource.kt`, `HongguoViewModel.kt` | **Không chỉnh sửa** | Nhận 100% bản vá API/protocol mới từ upstream |
| `build.gradle.kts`, `settings.gradle.kts`, `app/build.gradle.kts` | +1 dòng mỗi file + cấu hình fork updater | Khai báo module `:subengine` và trỏ updater về repo fork |
| `Update*.kt` (bộ cập nhật) | Tách khỏi upstream (`cd6d714`) | Trỏ về `dangtrandang/hongguo-android` và tắt tự động kiểm tra mặc định |
| `EpisodePlayerScreen.kt`, `PlayerMoreSheet.kt`, `DetailScreen.kt` | Hook tối thiểu (~70 dòng) | Gắn `VietnameseSubtitleOverlay`, cài đặt phụ đề và nút dịch metadata |
| Các màn hình UI Mobile & TV (`AppNavigation`, `DiscoveryScreens`, `ImmersiveScreens`, `MyScreen`, `Tv*.kt`, ...) | Việt hóa chuỗi hiển thị | Tách riêng tại `e127b52` và `fe85382`; nếu upstream refactor màn nào, lấy bản mới của upstream rồi áp lại tiếng Việt cho màn đó |
| `README.md` / `README.zh-CN.md` | `README.md` là bản tiếng Việt chính; `README.zh-CN.md` là bản gốc upstream | Khi merge upstream nếu conflict `README.md`, giữ `README.md` của nhánh này và cập nhật `README.zh-CN.md` nếu cần |

### Lệnh đồng bộ định kỳ

```powershell
git fetch upstream
git checkout main
git merge --ff-only upstream/main

git checkout feat/vi-llm-sub
git merge main
```

Sau khi merge, kiểm chứng lại bằng:

```powershell
.\gradlew.bat :subengine:testDebugUnitTest :app:assembleDebug --no-daemon
```
