# Vehicle Mapper ANPR (Offline Android)

A 100% offline, on-device Android Automatic Number Plate Recognition (ANPR) and traffic vehicle mapper built with Kotlin, Jetpack Compose, CameraX, Room, DataStore, and bundled on-device ML Kit.

## Architecture Overview

- **100% Offline Execution**: Zero runtime network calls and zero `INTERNET` permission required. Object detection (`mlkit:object-detection`) and Latin OCR (`mlkit:text-recognition`) are bundled directly inside the APK.
- **Multi-Camera Optics (`CameraCapabilitiesHelper`)**: Automatically selects the main rear lens (avoiding ultra-wide, macro, depth, and telephoto sensors), applies anti-glare negative EV bias where supported, supports tap-to-focus, torch, auto-torch after 2s of low light, zoom slider + auto-zoom for plates `< 120px`, and remembers your selected lens in DataStore.
- **Fast-Vehicle Tracking & Quality Gate**:
  - Single-flight `ImageAnalysis` (`STRATEGY_KEEP_ONLY_LATEST`) drops incoming frames while busy—never queues frames.
  - `FrameQualityGate` evaluates strided Laplacian sharpness, brightness, contrast, and highlight clipping.
  - `VehicleTracker` runs IoU + centroid matching (plus constant-velocity Kalman prediction on `HIGH`), collects the top N sharpest plate crops inside the virtual trigger zone, estimates vehicle speed, finalizes on exit or 1.5s dwell, and enforces 1 log per Track ID + configurable plate cooldown (default 20s).
  - `PlatePreprocessor` extracts lower-center vehicle ROI, refines via Sobel vertical-edge energy, upscales, and applies tier-scaled contrast enhancement (Otsu / 4x2 CLAHE), 3x3 median denoise, unsharp mask, mild deskew, and dual normal/inverted OCR.
- **Indian Plate Validation & Voting**:
  - Supports `XX 00 X 0000`, `XX 00 XX 0000`, `XX 00 XXX 0000`, and BH-series `00 BH 0000 XX`.
  - Position-aware OCR correction (digit slots `O->0, I->1, S->5, B->8, Z->2, G->6` and letter-slot reverse).
  - Validates all 38 Indian State/UT RTO codes with Levenshtein distance `<= 1` auto-correction.
  - Per-character weighted majority vote (`PlateVoter`): auto-accepts when confidence meets tier threshold and `>= 2` reads agree; otherwise flags the row `VERIFY` in amber.
- **Durable Offline Persistence & Excel Export**:
  - Room database (`vehicle_mapper_anpr.db`) autosaves every log immediately with 160px-capped local JPEG thumbnails and monotonic `Sr. No.` surviving kills/deletes/restarts.
  - Pure-Kotlin OOXML `.xlsx` exporter produces `Vehicle_Mapper_Report_YYYY-MM-DD.xlsx` with two sheets (`Vehicle_Logs` with frozen bold header + `Class_Summary` with live `SUM` formula) shared via Android Share Sheet (`FileProvider`) or saved via SAF (`CreateDocument`).

## Threshold Tuning Per Phone Class

| Setting | LOW (<= 3 GB / Budget) | MID (4 GB / Mid-Range) | HIGH (6+ GB / Flagship) |
|---|---|---|---|
| Camera Resolution | 640x480 | 1280x720 | 1920x1080 |
| Max Detection Rate | 7 FPS | 13 FPS | 24 FPS |
| Plate Crops / Track | 3 | 5 | 8 |
| OCR Reads / Vehicle | Top 2 | Top 3 | Top 5 |
| Preprocessing | Gray + Otsu + Upscale | + CLAHE + Median + Unsharp | + Deskew + Dual Normal/Inverted OCR |
| Tracker | IoU | IoU + Centroid | Kalman + Speed Estimate |
| Auto-Accept Confidence | 70% | 70% | 80% |
| Thumbnail JPEG Quality | 60% | 70% | 85% |

### Field Tuning Tips
- **Bright Daylight / Reflective HSRP Plates**: Lower `Blur Gate` to `45-55` and keep Auto-Accept at `70%`.
- **Night / Highway Toll Booths**: Keep `Auto-Torch` enabled; switch to `Stationary` mode for queued toll lanes.
- **Long Multi-Hour Shifts on Battery**: Select `Performance Mode -> Balanced` or `Battery Saver` in Settings; the Runtime Governor also automatically steps down when battery drops below 20% (or <30% unplugged) or when thermal throttling is detected.

## Building & Testing

```bash
gradle :app:assembleDebug
gradle :app:testDebugUnitTest
```
