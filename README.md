# Animator_D

A light-themed Android 2D frame-by-frame animation editor built with Kotlin and Jetpack Compose.

## Features

- Local animation library and named projects
- Drawing tools: brush, eraser, rectangle, ellipse and line
- Color palette, brush-size control, fill and eyedropper
- Select and move vector objects
- Frame timeline, duplicate/add/delete frames and per-frame duration
- Optional smooth interpolation between matching objects
- Playback preview
- Automatic local saving every 10 seconds
- Import/export project files and MP4 export

## Build

Open this repository in Android Studio (Hedgehog or newer), allow Gradle sync, then run the `app` configuration on an Android device (minimum Android 8.0 / API 26).

A GitHub Actions workflow builds a debug APK on pushes to `main`.
