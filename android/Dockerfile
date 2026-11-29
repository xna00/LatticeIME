# LatticeIME android 构建镜像（自包含，不依赖外部 localhost/*-build）。
#   构建：podman build -t lattice-build -f android/Dockerfile .
#   用法：podman run --rm -v $PWD:/project:z -v lattice-gradle-cache:/root/.gradle \
#           lattice-build -c 'cd /project/android && gradle :app:assembleDebug :app:testDebugUnitTest'
#   依赖：JDK 17（JavaVersion 17）+ Android SDK 36（compileSdk 36）+ Gradle 8.13（wrapper 同版本）。
#   无 native：不装 NDK/CMake。
FROM docker.io/library/eclipse-temurin:17-jdk-jammy

# 解压/下载工具（基础镜像未含 unzip）
RUN apt-get update \
 && apt-get install -y --no-install-recommends unzip curl ca-certificates \
 && rm -rf /var/lib/apt/lists/*

ENV ANDROID_HOME=/opt/android-sdk \
    ANDROID_SDK_ROOT=/opt/android-sdk \
    PATH=$PATH:/opt/android-sdk/cmdline-tools/latest/bin:/opt/android-sdk/platform-tools

# Android cmdline-tools（sdkmanager，固定版本可复现）
ARG SDK_TOOLS=11076708
RUN mkdir -p "$ANDROID_HOME/cmdline-tools" \
 && curl -fsSL -o /tmp/tools.zip \
      "https://dl.google.com/android/repository/commandlinetools-linux-${SDK_TOOLS}_latest.zip" \
 && unzip -q /tmp/tools.zip -d "$ANDROID_HOME/cmdline-tools" \
 && mv "$ANDROID_HOME/cmdline-tools/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest" \
 && rm /tmp/tools.zip

# SDK 组件（platform-tools + android-36 + build-tools 36）+ 接受许可
RUN yes | sdkmanager --licenses \
 && sdkmanager "platform-tools" "platforms;android-36" "build-tools;36.0.0"

# Gradle 8.13（与 wrapper 同版本；腾讯云镜像，容器内直接 `gradle` 无需 wrapper 下载）
ARG GRADLE_VERSION=8.13
RUN curl -fsSL -o /tmp/gradle.zip \
      "https://mirrors.cloud.tencent.com/gradle/gradle-${GRADLE_VERSION}-bin.zip" \
 && unzip -q /tmp/gradle.zip -d /opt \
 && rm /tmp/gradle.zip \
 && ln -s "/opt/gradle-${GRADLE_VERSION}/bin/gradle" /usr/local/bin/gradle

WORKDIR /project
CMD ["gradle", "--version"]
