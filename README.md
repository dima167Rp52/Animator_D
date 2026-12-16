# Animator_D

A light-themed Android 2D animation editor built with Kotlin and Jetpack Compose.

## Current features

- Local library of named animation projects
- Autosave every 10 seconds and on exit
- Brush, eraser, rectangle, oval and line tools
- Brush-size control and a preset color palette
- Undo button to revert the last drawing, fill or move action (up to 50 checkpoints)
- HSV color square, hue slider and alpha/transparency control
- Contiguous pixel flood fill: fills only the connected region matching the tapped pixel color, with other colors acting as boundaries
- Eyedropper, region selection and object movement
- Text tool with the selected color
- Frame timeline, duplicate/add/delete, per-frame duration
- Manual frame duration in milliseconds, seconds, minutes or hours
- Playback preview and smooth interpolation between matching object IDs
- Scrollable editor layout, pinch zoom, two-finger pan and zoom buttons
- Native MP4 export, including text and raster fill layers
- Import and export of editable project files

## Build

Open in Android Studio, allow Gradle sync and run the app configuration on an Android device.

GitHub Actions builds a debug APK on every push to main. The APK is published as the Animator_D-debug-apk workflow artifact.
