# MBSA — Mobile Broadcast Studio App

**By Nova Tech**

MBSA is an Android broadcast and production studio with five independent operating modes.

## Operating modes

| Mode | Inputs | Aspect-ratio behavior |
|---|---|---|
| Game Mode | Screen capture | Configurable canvas and letterboxing/padding behavior |
| Camera Mode | Camera | Camera-specific controls and supported output formats |
| TV Mode | Video, images, text and media scenes | No camera, no screen capture, no letterbox fields |
| Gamer With Camera | Screen capture + camera | Game canvas behavior plus camera overlay |
| TV With Camera | TV media scenes + camera | Camera-supported formats such as 16:9, 4:3 and 1:1; no artificial fields when the camera supports the selected format |

## Mode-dependent permissions and sources

- TV Mode must not request camera or screen-capture access.
- Game Mode requests screen-capture consent only when the user starts screen capture.
- Camera Mode requests camera access only when the user enables the camera.
- Gamer With Camera can use both screen capture and camera.
- TV With Camera uses media sources and camera, but never screen capture.

Android requires a user-approved MediaProjection session for screen capture. Camera access is subject to Android permissions and device capabilities.

## Project

Native Android application written in Kotlin with Jetpack Compose.

The initial project establishes the mode-selection interface and mode-specific source requirements. Capture, camera, media composition, audio mixing, recording and streaming are developed as separate modules.


## Custom RTMP / RTMPS profiles

The app now includes a local profile manager for custom RTMP and RTMPS destinations:
- profile name, server URL and stream key;
- URL validation for `rtmp://` and `rtmps://`;
- save, select, edit by loading into the form, and delete profiles.

**Current limitation:** profiles are saved in app-local preferences. Stream keys are not encrypted in this first prototype. The profile screen does not yet transmit video; the encoder, audio pipeline and RTMP transport still need implementation.

## Build APK

GitHub Actions builds a debug APK on pushes to the default branch. Open the repository's **Actions → Android APK** workflow run and download the `MBSA-debug-apk` artifact after a successful run.
