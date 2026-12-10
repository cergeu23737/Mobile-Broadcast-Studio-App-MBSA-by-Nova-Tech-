# MBSA — Mobile Broadcast Studio App

**Nova Tech**

MBSA is a native Android broadcast studio built with Kotlin, Jetpack Compose and RootEncoder.

## Studio modes

- **Game Mode** — screen capture and internal device audio where Android supports playback capture.
- **Camera Mode** — camera video and microphone audio.
- **TV Mode** — selected video or image as the scene; audio is taken only from the selected media file. Images and silent videos remain silent. The microphone and camera are not used.
- **Gamer With Camera** — screen capture, camera picture-in-picture, game audio and microphone.
- **TV With Camera** — media scene with camera picture-in-picture; audio still comes only from the media file. No microphone audio.

## Scene controls

- Select the operating mode before entering the studio.
- Request only the runtime permissions needed by the selected mode. Android's separate screen-capture consent appears when starting a game capture.
- Add media and multiple independently positioned text captions in TV modes.
- Save and restore local scene presets, including media order, per-layer transforms and volume, captions, camera PiP placement, and output settings.
- Adjust media scale and horizontal/vertical position.
- Adjust caption horizontal/vertical position.
- Configure 720p/1080p output, video bitrate, frame rate and audio bitrate.

## Streaming

- RTMP and RTMPS profiles with server URL and stream key.
- Profile data is stored locally on the device.
- H.264 video and AAC audio are prepared through RootEncoder.
- Connection status, bitrate updates, start and stop controls are shown in the broadcast screen.

For Telegram Live, enter the server URL and stream key supplied by Telegram in a profile. The endpoint is assembled from the server URL and key.

## Current limitations

- The scene editor includes a touch preview: drag the primary media layer with one finger and pinch to scale it; drag the active text layer to reposition it. Scene presets can be saved locally and restored later. The preview shows a still image or the first video frame, not a live encoder monitor.
- TV mode currently uses the first selected media item; playlist switching is not implemented.
- Camera picture-in-picture position and size are adjustable with controls; direct touch dragging is not implemented. Additional media-layer transforms are passed through in both TV Mode and TV With Camera.
- Profiles are stored in app preferences; stream keys are not encrypted yet.
- A successful Android build does not prove a successful live broadcast. RTMP/Telegram streaming still requires testing on a physical device against a real server. No successful Telegram test is claimed yet.

## Build

GitHub Actions builds a debug APK on pushes to the default branch. Open Actions → Android APK and download the MBSA-debug-apk artifact after a successful run.
