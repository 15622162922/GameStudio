# Third-party materials

The [project license](LICENSE) applies to GameStudio's own code. Dependencies and third-party assets keep their original terms. This repository contains the Android host and four community examples. The optional enhancement bundle is distributed separately only when its inputs have been cleared.

## Checked-in files

| Material | Source and terms | Use |
| --- | --- | --- |
| Gradle Wrapper 9.8.2 | [Gradle source](https://github.com/gradle/gradle/tree/v9.8.2/gradle/wrapper), [Apache-2.0](https://github.com/gradle/gradle/blob/v9.8.2/LICENSE), [checksums](https://gradle.org/release-checksums/) | Build launcher and scripts. The distribution digest is pinned in the wrapper properties. |
| Material Icons 1.017, Copyright 2018 Google, Inc. | [Original font](https://github.com/google/material-design-icons/blob/master/font/MaterialIcons-Regular.ttf), [included Apache-2.0 text](app/src/main/assets/MaterialIcons-LICENSE.txt) | Legacy sidebar glyphs. |
| GameStudio launcher artwork | Created for this project using OpenAI image generation. The single-colour vector was drawn separately. | Launcher, notifications and console header. |
| Dashboard [screenshot](docs/images/overview.png) | Captured from GameStudio on an Odin 3 Portal with an optional plugin installed. | Documentation only. |

The expected SHA-256 values of the wrapper JAR, font and images are recorded in [scripts/verify.py](scripts/verify.py).

## Build-time downloads

- [ONNX Runtime Android QNN 1.29.0](https://repo.maven.apache.org/maven2/com/microsoft/onnxruntime/onnxruntime-android-qnn/1.29.0/) supplies only the Java classes used by the bridge. The build verifies the archive and extracts `classes.jar`. The [MIT license](app/src/main/assets/licenses/onnxruntime-LICENSE.txt) is included in the host.
- [Checker Framework qualifiers 3.33.0](https://repo.maven.apache.org/maven2/org/checkerframework/checker-qual/3.33.0/) include an [MIT license](app/src/main/assets/licenses/checker-qual-LICENSE.txt).
- [Release dependency inventory](docs/runtime-dependencies.tsv) lists the resolved Gradle runtime components and the separate ONNX API input. It includes metadata-only components and version alignment BOMs. License names come from the listed POMs or their parents. This inventory describes dependency resolution, not a file list for the final APK.

When changing a dependency, run `./gradlew :app:dependencies --configuration releaseRuntimeClasspath`, compare the result with the inventory, and review the relevant source, licenses and attribution requirements before release.

## Optional inputs

The engine catalog describes compatibility with previously prepared packages. No native frame-generation probes, QNN runtime, model weights, compiled shaders, or vendor upscaling sources are supplied by this repository. The integrity checks for locally imported packages do not grant redistribution rights.
