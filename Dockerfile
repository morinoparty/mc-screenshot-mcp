# Fabric mod をビルドする段
FROM eclipse-temurin:25-jdk@sha256:eb239215d8ac266fa3bee3a79b24274dcfb53ce7e762d24d2147685435b1aaec AS build
WORKDIR /src
COPY . .
ARG VERSION=VersionPlaceholder
RUN sed -i "s/VersionPlaceholder/${VERSION}/" gradle.properties && ./gradlew :fabric:build -x test --no-daemon

FROM debian:trixie-slim@sha256:8aa5a7bf5a1955bddbe7d74fcdd0b91ab30e74362a8b73af672b0481b35b44a0
# gamescope は trixie では backports の contrib にだけある。Java は portablemc が Mojang の JVM を取得するので入れない
RUN echo 'deb http://deb.debian.org/debian trixie-backports main contrib' > /etc/apt/sources.list.d/backports.list \
 && apt-get update \
 && apt-get install -y --no-install-recommends -t trixie-backports gamescope \
 && apt-get install -y --no-install-recommends \
      ca-certificates curl jq coreutils \
      mesa-vulkan-drivers libgl1-mesa-dri libgl1 libegl1 xwayland \
      libx11-6 libxext6 libxcursor1 libxrandr2 libxi6 libxxf86vm1 libxkbcommon0 \
      libwayland-client0 libwayland-egl1 libasound2t64 libudev1 \
 && rm -rf /var/lib/apt/lists/*
COPY --from=ghcr.io/astral-sh/uv:0.13.13@sha256:b22461f453ec935bce4a4c3f81f6a0b108868936a28d19ba268187a561bb27af /uv /uvx /usr/local/bin/
# portablemc をイメージに入れておき、起動のたびに PyPI へ行かないようにする
ENV UV_CACHE_DIR=/opt/uv-cache
RUN uvx portablemc@5.0.6 --help > /dev/null
COPY client /app/client
COPY --from=build /src/fabric/build/libs/ /app/fabric/build/libs/
# /data に永続ボリュームを付ける (ゲーム本体・JVM・ワールドのキャッシュで約 1GB)
# Debian の gamescope は /usr/games に入る
ENV PATH=/usr/games:$PATH
ENV MCSS_INSTANCE=/data
ENTRYPOINT ["/app/client/run.sh"]
