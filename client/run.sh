#!/usr/bin/env bash
# Start the screenshot client and join a server.
#   client/run.sh <host> [port]      (or set MCSS_SERVER_HOST / MCSS_SERVER_PORT)
# Env: MCSS_INSTANCE (default ./instance), MCSS_USERNAME (ScreenshotBot), MCSS_MCP_PORT (25580),
#      MCSS_WIDTH/MCSS_HEIGHT (1920x1080), MCSS_HEADLESS (auto: 1 when there is no display),
#      MCSS_MCP_BIND (127.0.0.1) and MCSS_MCP_TOKEN (required when MCSS_MCP_BIND is not loopback),
#      MCSS_IDLE_SECONDS (300: leave the server after this long without tool calls; 0 = stay).
# The bot joins the server on the first tool call, not at start.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(dirname "$here")"
host="${1:-${MCSS_SERVER_HOST:?usage: $0 <host> [port]}}"
port="${2:-${MCSS_SERVER_PORT:-25565}}"
inst="${MCSS_INSTANCE:-$root/instance}"
width="${MCSS_WIDTH:-1920}"
height="${MCSS_HEIGHT:-1080}"

mkdir -p "$inst/mods" "$inst/shaderpacks" "$inst/config" "$inst/.cache"

# 1. mods and shader packs from the manifest, verified by sha512
rm -f "$inst"/mods/*.jar
first_pack=""
while read -r dir id _; do
  [[ -z "$dir" || "$dir" == \#* ]] && continue
  read -r url name sha < <(curl -fsSL -A mc-screenshot-mcp "https://api.modrinth.com/v2/version/$id" |
    jq -r '(.files | map(select(.primary)) + .)[0] | [.url, .filename, .hashes.sha512] | @tsv')
  cached="$inst/.cache/$sha"
  if [[ ! -f "$cached" ]]; then
    curl -fsSL -o "$cached.part" "$url"
    echo "$sha  $cached.part" | sha512sum -c --quiet
    mv "$cached.part" "$cached"
  fi
  cp "$cached" "$inst/$dir/$name"
  [[ "$dir" == shaderpacks && -z "$first_pack" ]] && first_pack="$name"
done < "$here/modrinth.txt"

# 2. this mod (build it first: ./gradlew :fabric:build)
jar=$(ls -t "$root"/fabric/build/libs/mc-screenshot-mcp-fabric-*.jar | head -1)
cp "$jar" "$inst/mods/"

# 3. presets (edit client/presets/*.txt), default options and shader selection on first run only
ln -sfn "$here/presets" "$inst/mcp-presets"
[[ -f "$inst/options.txt" ]] || cp "$here/options.txt" "$inst/options.txt"
[[ -f "$inst/config/iris.properties" ]] || printf 'enableShaders=true\nshaderPack=%s\ndisableUpdateMessage=true\n' "$first_pack" > "$inst/config/iris.properties"

# 4. launch
launch=(uvx portablemc@5.0.6 --main-dir "$inst" start fabric:26.3:0.20.1
  -u "${MCSS_USERNAME:-ScreenshotBot}" --resolution "${width}x${height}"
  "--jvm-arg=-Xmx4G,-Dmcscreenshot.port=${MCSS_MCP_PORT:-25580},-Dmcscreenshot.server=$host:$port,-Dmcscreenshot.idleSeconds=${MCSS_IDLE_SECONDS:-300}")
headless="${MCSS_HEADLESS:-$([[ -z "${DISPLAY:-}${WAYLAND_DISPLAY:-}" ]] && echo 1 || echo 0)}"
if [[ "$headless" == 1 ]]; then
  # cage needs a runtime dir; containers usually have none
  if [[ -z "${XDG_RUNTIME_DIR:-}" ]]; then
    XDG_RUNTIME_DIR="$(mktemp -d)"
    export XDG_RUNTIME_DIR
  fi
  # Headless Wayland compositor composited with GLES on the first render node; the game runs through Xwayland
  # (glamor), so its GL is on the GPU. Native Wayland EGL fails with "glGetError mismatch", Xvfb falls back to
  # llvmpipe and gamescope needs Vulkan extensions GCN1 lacks. Check the log for "OpenGL Renderer".
  # The headless output starts at 1280x720, so resize it before starting the game.
  export WLR_BACKENDS=headless WLR_RENDERER="${WLR_RENDERER:-gles2}" WLR_LIBINPUT_NO_DEVICES=1
  exec cage -- sh -c 'wlr-randr --output HEADLESS-1 --custom-mode "$0" && exec "$@"' \
    "${width}x${height}" "${launch[@]}"
fi
exec "${launch[@]}"
