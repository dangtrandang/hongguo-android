<div align="center">

<img src="docs/images/logo.png" width="112" alt="Hongguo VN logo">

# Hongguo VN (Android)

**Ứng dụng xem phim ngắn Hongguo (红果短剧) bản Việt hóa kèm phụ đề tiếng Việt bằng AI (nạp mọi API LLM).**

Fork từ [OOIUa/hongguo-android](https://github.com/OOIUa/hongguo-android) · Nhánh phát triển: `feat/vi-llm-sub` · Kotlin + Jetpack Compose + Media3

[中文原版 README](README.md) · [Tính năng](#tính-năng-chính) · [Kiến trúc SubEngine](#kiến-trúc-module-subengine) · [Cấu hình API](#hướng-dẫn-cấu-hình-api) · [Chi phí ước tính](#chi-phí-api-ước-tính) · [Build & Test](#build--kiểm-thử) · [Đồng bộ Upstream](#quy-trình-đồng-bộ-upstream)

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
- **Việt hóa giao diện ứng dụng**:
  - Việt hóa 4 tab chính (`Trang chủ`, `Khám phá`, `Tủ phim`, `Của tôi`), màn hình Chi tiết phim, Lịch phim mới, Bảng xếp hạng, Trình phát, Đạn mạc, và toàn bộ Cài đặt.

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
# Chạy toàn bộ 38 unit tests độc lập của :subengine
.\gradlew.bat :subengine:testDebugUnitTest --no-daemon

# Build Debug APK
.\gradlew.bat :app:assembleDebug --no-daemon

# Cài lên thiết bị Android qua ADB
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

---

## Quy trình đồng bộ Upstream

Repo giữ `main` sạch theo [OOIUa/hongguo-android](https://github.com/OOIUa/hongguo-android) và tách riêng toàn bộ phát triển trên `feat/vi-llm-sub`. Phần API/Protocol (`com/hongguo/api/**`) và Player core (`VideoPlayer.kt`, `ProgressiveVideoDataSource.kt`, `HongguoViewModel.kt`) **không bị chỉnh sửa**, nên khi upstream ra bản vá mới:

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

> Lưu ý: Nếu upstream đổi chữ ký `ProgressiveMedia.Session`, chỉ cần cập nhật đúng 1 file adapter `app/src/main/java/com/hongguo/android/subtitle/ProgressiveSessionMediaInputLease.kt` — toàn bộ `:subengine` giữ nguyên không đổi.
