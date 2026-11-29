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

## What's New (v1.1)

### Auto Capture (no shutter tap)
- Tap the **AUTO ON / AUTO OFF** chip at the top-left of the camera to switch modes (also in Settings → Auto Capture).
- With Auto ON the app reads all text in the frame every 280–650 ms (by phone tier), finds a valid Indian plate
  (`AutoPlateLocator`), crops the **plate** and the **vehicle**, confirms the number across frames, and logs it automatically
  with Mapper Class + plate type (**Private** white / **Commercial** yellow / **EV** green).
- A plate seen only once is still logged, but flagged **VERIFY** so you can check the image.
- Scanning starts by itself when the app opens (Settings → "Start scanning as soon as the app opens").

### Reports portal (tap **REPORTS** in the header)
- **Search** button for vehicle number / class, plus filters for Date, Mapper Class, Private / Commercial / EV and Verify-only.
- Vehicle summary cards and a **Class × Private / Commercial / EV** table (tap any row or card to filter).
- Every result shows the cropped plate and vehicle images; tap one for the large images, then Edit / Fix or Delete.
- **Excel** and **Images ZIP** download buttons save to `Downloads/VehicleMapper` (Android 10+, no permission;
  Android 9 and below opens the "Save as" picker). The share icons send the file to WhatsApp, Gmail, Drive and so on.
  Downloads contain exactly the vehicles currently shown (search + filters applied).

### Excel report
`All_Vehicles` (plate image embedded in each row) • `Class_Summary` (class × plate type with live SUM formulas)
• one sheet per Mapper Class • `Private`, `Commercial`, `EV` sheets. Landscape, fit-to-width printing, filter buttons on every sheet.

### Images ZIP
`<Class>/<Plate Type>/<SrNo>_<PLATE>_plate.jpg` and `_vehicle.jpg`, plus `index.csv` and the Excel report.

### Fixes
- Crash: "trying to use a recycled bitmap" when closing / saving the capture dialog.
- Crash: out of memory on manual capture (12–50 MP stills are now capped at 2560 px and rotated + scaled in one pass).
- Crash: exceptions in the fallback camera analyzer could kill the frame thread.
- Lag: a full-resolution copy of *every* frame was made for the burst buffer (now about 3 per second);
  the tracker no longer crops/scores plate regions on every frame; frames are skipped while the splash, settings,
  reports or dialogs are open.
- Auto-zoom ran away to 2.5× (it multiplied on every frame); now rate-limited to one step per 1.5 s and capped at 2×.
- Pause toggling performed side effects inside a state update.
- Plate thumbnails were only 160 px wide; plate crops are now saved at up to 640 px and a vehicle crop (960 px) is saved too.
  The database migrates automatically (v1 → v2), so existing logs are kept.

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
