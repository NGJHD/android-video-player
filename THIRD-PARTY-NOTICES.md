# Third-party notices

Sharp Player's own source code is MIT licensed (see `LICENSE`). This repository contains no third-party binaries except the
Gradle wrapper.

The **APK** also contains the parts below. nextlib is under the GNU GPL v3, so **the APK as a whole is distributed under the
GPL v3** (`licenses/GPL-3.0.txt`). Its complete source is this repository at the release's tag, plus the projects linked here,
all used unmodified. Exact versions are in `app/build.gradle.kts`.

| Part | Used for | Licence | Source |
|---|---|---|---|
| nextlib | FFmpeg for Media3 | GPL v3 | https://github.com/anilbeesetti/nextlib |
| FFmpeg, and the libraries nextlib builds with it (such as libass and dav1d) | Sound, unusual formats, damaged files | LGPL/GPL and others, as built by nextlib | https://ffmpeg.org |
| AndroidX Media3, Jetpack Compose, Material Icons | Playback, interface | Apache 2.0 | https://github.com/androidx |
| Kotlin and its libraries | Language | Apache 2.0 | https://github.com/JetBrains/kotlin |

## AMD FidelityFX CAS

The CAS part of the shader in `Sharpen.kt` follows AMD's FidelityFX Contrast Adaptive Sharpening:

> Copyright (c) 2020 Advanced Micro Devices, Inc. All rights reserved.
>
> Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation
> files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy,
> modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the
> Software is furnished to do so, subject to the following conditions:
>
> The above copyright notice and this permission notice shall be included in all copies or substantial portions of the
> Software.
>
> THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE
> WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR
> COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE,
> ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
