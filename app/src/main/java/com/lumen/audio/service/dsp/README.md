# Float DSP and Canvas integration

## DSP contract

FloatDspChainProcessor and StereoBalanceProcessor preserve the incoming channel layout and sample encoding. Mono and stereo PCM16, packed little-endian PCM24, integer PCM32 and float are supported from 8 to 384 kHz. Stereo PCM16 and float through 192 kHz can use the existing JNI engine for ten filters. Extended banks and formats use the same stages in Kotlin. Decoder and device capabilities determine the format delivered by Media3. USB bit-perfect mode locks the controls and passes audio through without quantizing it.

Graphic mode keeps the original ten slots and can interleave ten additional frequencies. Parametric mode lets users edit ten peak or shelf filters. The same custom preset store saves all three layouts. Track and album ReplayGain use local tags instead of LUFS normalization while selected. The Effects screen samples stereo peaks only while started.

The packaged AutoEQ filter parameters and the adapted ReplayGain reader originate in SpatialFlow 1.8.4 by Shubham Karande under Apache 2.0. See the repository LICENSE and NOTICE. The optional online catalog uses [AutoEq](https://github.com/jaakkopasanen/AutoEq) model measurements. A valid index is reused for 24 hours and retained when a refresh fails. Saved presets remain in local settings independently of the cache.

DspConfig is immutable. DspBands defensively copies arrays and exposes no mutable storage. Control updates prepare coefficients and oscillator increments before publishing one volatile snapshot. queueInput reads it without locking. RBJ transposed direct-form II stores nine adjacent floats per band. Flat bands within 0.05 dB are skipped. Parameters ramp over approximately 5 ms. State updates flush denormals and guard non-finite values. A bounded Pade soft clipper follows all stages.

Each flush preallocates a 32 KiB output buffer. Delay lines are allocated or cleared outside queueInput. Large inputs are consumed in aligned chunks without growing output storage. Empty buffers return immediately. A malformed final partial PCM frame is discarded rather than leaving the sink stuck. No native library or dependency was added.

## Activation lifecycle

1. Flat or disabled EQ and both spatial stages disabled make isActive return false. Media3 excludes the processor from the active list. No DSP idle callback or timer runs.
2. Changes to an active chain become visible at its next input buffer. Individual stages ramp without rebuilding the sink.
3. Total activation changes send DspSinkReconfiguration through an ExoPlayer PlayerMessage on the playback thread. It reapplies the sink's unchanged skip-silence value. In pinned Media3 1.10.1 this drains processors, preserves already-written audio and media position, then rebuilds the active processor list. It does not seek, replace media, reset AudioTrack, alter play intent or toggle silence removal. This supports non-seekable streams.
4. A flush resets histories and starts a 5 ms dry-to-wet ramp. Old active callbacks arriving after disable ramp toward dry. New sample rates are staged until flush, keeping old stream coefficients valid while draining.
5. Main and prepared crossfade players own separate DSP processors and sink targets. They transfer together at handoff. Network wake mode, shared streaming HTTP, existing index guards and bitmap guards are preserved.

The drain behavior was checked against Media3 tag 1.10.1: DefaultAudioSink.setSkipSilenceEnabled, setAudioProcessorPlaybackParameters, applyAudioProcessorPlaybackParametersAndSkipSilence and AudioProcessingPipeline.flush. Recheck these methods when upgrading Media3. Tests verify the unchanged silence policy and active-list changes with stable formats.

Real-time 8D adds zero lookahead latency, not zero device latency. It performs no offline conversion. Controls publish synchronously, independent of the 250 ms preference debounce. Next-buffer application and 5 ms smoothing do not establish an end-to-end sub-10-ms acoustic guarantee: decoder, AudioTrack and Bluetooth buffering still apply. No device listening or frame-time measurement was performed.

## Controls

EffectsScreen adds Material 3 cards without replacing legacy effects. Sliders read isolated derived state rather than invalidating the entire screen. EQ includes eight presets, preamp, ten compact gain sliders and per-band Q. Presets share immutable settings.

AudioPlaybackService.setDspConfig updates both players immediately. DspPreferences uses existing AppSettings, exclusively under float_dsp_. Existing DebouncedPreferenceWrites combines slider changes, flushes at drag completion and flushes on disposal. Malformed stored types and non-finite values use safe defaults.

## Canvas integration for FullPlayer

The orchestrator owns the FullPlayer.kt insertion; this lane does not edit that file. Import com.lumen.audio.ui.canvas.CanvasBackdropOverlay and place it behind the full-player controls:

```kotlin
@Composable
fun CanvasBackdropOverlay(
    artworkModel: Any?,
    canvasUrl: String?,
    paletteColors: List<Color>,
    transitionStyle: CanvasTransitionStyle,
    isVisible: Boolean,
    isPlaying: Boolean,
    modifier: Modifier = Modifier
)
```

Use Modifier.fillMaxSize(), set isVisible only while expanded, and pass the playing state. The overlay also checks lifecycle visibility and screen interactivity. Hidden or screen-off composition releases video and stops frame callbacks. Paused playback stops animation and releases video, retaining static artwork and glow. Visible playing composition uses one draw-phase clock and GPU-layer crossfade, shuffle, push or flip transforms. Artwork requests are bounded to 960 pixels. Optional progressive video is muted with audio tracks disabled and a short buffer; errors fall back to artwork. Streaming manifests are not supported by this progressive-video path.

CanvasTransitionStyle.load and style.persist store the enum under canvas_transition_style; unknown values use CROSSFADE. The overlay takes a selected style rather than changing preferences.

CanvasBackdropRepository takes context.cacheDir and exposes get(trackKey, metadataUrl = null) and store(trackKey, canvasUrl, metadataUrl = null). It works without any metadata service. An explicit public HTTPS endpoint can return a shallow JSON object containing a canvasUrl string or null. Missing metadata falls back to artwork. Requests use a constrained child of SharedHttpClients.api with cancellable bounded body reads. Metadata and video prohibit credentials, alternate ports, cleartext, redirects, private DNS results, local addresses and configured proxies. JSON is limited to 16 KiB and scalar fields. SHA-256 cache filenames prevent path traversal. The cache holds 32 memory entries and 96 disk entries, with 24-hour positive and 15-minute negative TTLs. Disk failures and unavailable endpoints do not block audio playback.

## Verification

On December 7, 2026, the Windows equivalent of the requested command passed:

```text
gradlew.bat :app:compileDebugKotlin :app:testDebugUnitTest --max-workers=2
310 tests, 0 failures, 0 errors, 0 skipped
```

There are 30 new tests: 19 processor tests, 3 preference tests and 8 Canvas tests. Coverage includes bypass, empty buffers, downstream balance, unsupported formats, sample-rate changes, reset, concurrent snapshots, finite output, coefficient ramps, selective bass response, delayed crossfeed, orbit direction, persistence, visibility gating, transitions, metadata security, cache limits and corruption.

The throughput test processes ten seconds of 48 kHz stereo with all ten EQ bands, binaural and 8D enabled. It uses eight warmups and the median of five passes, asserting less than 200 ms for each encoding. The last full run measured:

| Input | Median | Throughput | Queue allocation |
| --- | ---: | ---: | ---: |
| PCM_FLOAT | 63.0791 ms | 158.53x realtime | 0 bytes |
| PCM16 | 79.5343 ms | 125.73x realtime | 0 bytes |

Thread allocation accounting also checks a newly published hot snapshot. These are desktop JVM measurements, not Android benchmarks or an upstream comparison. Pipeline inactivity establishes bypass structurally, not through device profiling. Device tests were deliberately excluded by the brief. Release signing was outside this lane.

## File manifest

Two existing files change:

- app/src/main/java/com/lumen/audio/service/AudioPlaybackService.kt
- app/src/main/java/com/lumen/audio/ui/EffectsScreen.kt

New files in app/src/main/java/com/lumen/audio/service/dsp/:

- DspParameters.kt
- DspPreset.kt
- DspPreferences.kt
- ParametricEqStage.kt
- BinauralSpatializerStage.kt
- Realtime8DStage.kt
- FloatDspChainProcessor.kt
- DspSinkReconfiguration.kt
- README.md

New files in app/src/main/java/com/lumen/audio/ui/canvas/:

- CanvasTransitionStyle.kt
- CanvasBackdropRepository.kt
- CanvasBackdropOverlay.kt

New tests:

- app/src/test/java/com/lumen/audio/service/dsp/FloatDspChainProcessorTest.kt
- app/src/test/java/com/lumen/audio/service/dsp/DspPreferencesTest.kt
- app/src/test/java/com/lumen/audio/ui/canvas/CanvasTransitionStyleTest.kt
