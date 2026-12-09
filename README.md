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
