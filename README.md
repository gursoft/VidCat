# VidCat

A video editor for Android and iOS, built with Kotlin Multiplatform and Compose Multiplatform.
Editing logic, the frame compositor, the audio mixer and every screen live in shared code
(`composeApp/src/commonMain`). Each platform supplies a small media layer:
Android in `androidMain` (MediaCodec, MediaMetadataRetriever, MediaStore) and iOS in Swift
(`iosApp/iosApp/PlatformBridge.swift`: AVFoundation, Photos).

The UI is Turkish on Turkish devices and English everywhere else.

## Open and run

**Android:** open the project folder in Android Studio (with the Kotlin Multiplatform plugin), sync, run `composeApp`. Requires Android 10+.

**iOS:** open `iosApp/iosApp.xcodeproj` in Xcode 15+, choose your team under Signing & Capabilities, run. Requires iOS 16+.
The "Compile Kotlin Framework" phase builds the shared code with Gradle.

Toolchain: Kotlin 2.1.21, Compose Multiplatform 1.8.2, AGP 8.10.1, Gradle 8.14.2, JDK 17.

## Features

| Area | What you can do |
| --- | --- |
| Layers | Unlimited tracks. The top row of the timeline is always drawn on top. Move a clip forward or back a layer, drag it to another row, hide or mute a whole row |
| Cutting | Split at the playhead, merge split parts back, trim by dragging handles (with snapping), trim start or end to the playhead, frame-by-frame stepping, pinch or button zoom |
| Audio | Detach audio from video, volume 0–200%, fade in/out, 3-band EQ (bass, mid, treble) with presets, voice effects (chipmunk, deep, robot, telephone, radio, echo, hall), speed and reverse |
| Transitions | Crossfade, dip to black/white, flash, slide left/right/up, wipe, zoom in/out, spin, circle; per cut or applied to all |
| News bands | Breaking news, scrolling ticker, lower third (name and title), live bug, scoreboard, headline; editable text and colors |
| Stickers | Emoji, Instagram-style location, date and time, animated stickers (heart, sparkle, confetti, REC, subscribe button, like, arrow) |
| Text | Fonts, color, size, bold, outline, shadow, background box; in/out animations including typewriter |
| Green screen | Chroma key with color presets or an eyedropper on the preview, similarity, smoothness and spill suppression |
| Look | Filters (vivid, cinematic, warm, cool, vintage, faded, mono, noir) plus brightness, contrast, saturation, warmth |
| Transform | Drag, pinch and rotate layers on the preview; scale, rotation, opacity, flip |
| Formats | Ready sizes for YouTube, Shorts, Instagram (Reels, Story, posts), TikTok, Facebook, X, LinkedIn, Snapchat, Pinterest, WhatsApp, Telegram, Twitch, Vimeo, Threads, plus custom sizes; fit or fill with blurred or colored background |
| Export | 480p to 4K, 24–60 fps, three quality levels; saved to the gallery (Movies/VidCat on Android, Photos on iOS) |
| Projects | Autosaved as JSON; duplicate and delete from the project list |
| Layout | Portrait and landscape layouts on phones and tablets |

## How it works

- **One compositor for preview and export.** `engine/Compositor.kt` draws a frame from the project at any time. The preview draws it live; the exporter draws every frame into a bitmap and sends it to the encoder, so the export matches the preview.
- **Frames** come from the platform decoder (`MediaMetadataRetriever` / `AVAssetImageGenerator`) through an async cache with prefetch during playback.
- **Audio** is decoded once to PCM, then `engine/Audio.kt` mixes all clips with speed, reverse, fades, EQ and voice effects. The same mixer renders a WAV for preview playback and feeds the encoder on export.
- **Green screen** is keyed on the CPU per decoded frame and cached.

## Known limits of this version

- Preview playback decodes frames on demand, so heavy projects (several video layers, 4K sources) may preview at a lower frame rate. Export is always frame-accurate.
- Export renders frame by frame on the CPU: expect roughly real time to a few times real time for 1080p, slower for 4K.
- Animated stickers are built-in animations; importing animated GIF files is not supported yet (GIFs import as a still image).
- No voice-over recording yet.
