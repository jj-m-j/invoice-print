#!/usr/bin/env bash
# invoice-print: 把 GitHub 最新构建（update.json + APK）同步到 Gitee（纯 shell，不依赖 python，不依赖 workflow）。
# 可在 MT 管理器终端（扩展包环境，提供 bash/curl/coreutils）或 Termux/Linux 下运行。
#
# 用法:
#   bash mirror-gitee.sh
# 可选环境变量:
#   GITEE_TOKEN / GITEE_REPO(默认 frozen520/invoice-print) / GITEE_BRANCH(默认 dist)
#   GITHUB_REPO(默认 jj-m-j/invoice-print) / GITHUB_RELEASE_TAG(默认 latest-build)
#   APK_FILE / UPDATE_JSON_FILE  指定本地文件，跳过 GitHub 下载
#   SYNC_RETRIES(默认18) / SYNC_RETRY_INTERVAL(默认10)  清单与 APK 不一致时的等待重试
#   MIRROR_CONFIG  配置文件路径（默认找脚本同目录 mirror-gitee.env、~/.config/invoice-print-mirror.env）
set -euo pipefail

if [ "${1:-}" = "-h" ] || [ "${1:-}" = "--help" ]; then
  sed -n '2,17p' "$0" | sed 's/^# \{0,1\}//'
  exit 0
fi

SCRIPT_DIR="$(cd "$(dirname "$0")" 2>/dev/null && pwd || echo .)"
CONFIG_FILE="${MIRROR_CONFIG:-}"
if [ -z "$CONFIG_FILE" ]; then
  if [ -f "$SCRIPT_DIR/mirror-gitee.env" ]; then
    CONFIG_FILE="$SCRIPT_DIR/mirror-gitee.env"
  elif [ -f "$HOME/.config/invoice-print-mirror.env" ]; then
    CONFIG_FILE="$HOME/.config/invoice-print-mirror.env"
  fi
fi
if [ -n "$CONFIG_FILE" ] && [ -f "$CONFIG_FILE" ]; then
  # shellcheck disable=SC1090
  . "$CONFIG_FILE"
fi
GITEE_TOKEN="${GITEE_TOKEN:-}"
if [ -z "$GITEE_TOKEN" ]; then
  echo "缺少 GITEE_TOKEN：请设置环境变量或在脚本同目录创建 mirror-gitee.env（GITEE_TOKEN=...）" >&2
  exit 1
fi
for cmd in curl base64 grep sed tr mktemp; do
  command -v "$cmd" >/dev/null 2>&1 || { echo "缺少依赖命令: $cmd" >&2; exit 1; }
done

GITEE_REPO="${GITEE_REPO:-frozen520/invoice-print}"
GITEE_BRANCH="${GITEE_BRANCH:-dist}"
GITHUB_REPO="${GITHUB_REPO:-jj-m-j/invoice-print}"
RELEASE_TAG="${GITHUB_RELEASE_TAG:-latest-build}"
SYNC_RETRIES="${SYNC_RETRIES:-18}"
SYNC_RETRY_INTERVAL="${SYNC_RETRY_INTERVAL:-10}"
GITEE_API="https://gitee.com/api/v5/repos/$GITEE_REPO"

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
MANIFEST="$TMP/update.json"
APK="$TMP/app-release.apk"

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  else
    openssl dgst -sha256 "$1" | awk '{print $NF}'
  fi
}
sha1_of_stdin() {
  if command -v sha1sum >/dev/null 2>&1; then
    sha1sum | awk '{print $1}'
  else
    openssl dgst -sha1 | awk '{print $NF}'
  fi
}
blob_sha_of() {
  local size
  size=$(wc -c < "$1" | tr -d ' ')
  { printf 'blob %s\0' "$size"; cat "$1"; } | sha1_of_stdin
}

fetch_manifest() {
  if [ -n "${UPDATE_JSON_FILE:-}" ]; then
    cp "$UPDATE_JSON_FILE" "$MANIFEST"
    return 0
  fi
  # 1) GitHub API（不走 raw CDN 缓存）
  if curl -fsSL --retry 2 --max-time 30 -H "User-Agent: invoice-print-mirror" \
      "https://api.github.com/repos/$GITHUB_REPO/contents/update.json?ref=main" -o "$TMP/api.json" 2>/dev/null; then
    if grep -oE '"content"[[:space:]]*:[[:space:]]*"[^"]*"' "$TMP/api.json" | head -1 \
        | sed 's/^[^:]*:[[:space:]]*"//; s/"$//' | sed 's/\\n//g' | base64 -d > "$MANIFEST" 2>/dev/null && [ -s "$MANIFEST" ]; then
      return 0
    fi
  fi
  # 2) 退回 raw.githubusercontent.com
  curl -fsSL --retry 3 --max-time 30 \
    "https://raw.githubusercontent.com/$GITHUB_REPO/main/update.json?t=$(date +%s)" -o "$MANIFEST"
}

fetch_apk() {
  if [ -n "${APK_FILE:-}" ]; then
    cp "$APK_FILE" "$APK"
    return 0
  fi
  curl -fL --retry 4 --retry-all-errors --max-time 300 --silent --show-error \
    -o "$APK" "https://github.com/$GITHUB_REPO/releases/download/$RELEASE_TAG/invoice-print-release.apk?t=$(date +%s)"
}

parse_manifest() {
  VERSION_CODE=$(grep -oE '\\"versionCode\\": *[0-9]+' "$MANIFEST" | head -1 | grep -oE '[0-9]+' || true)
  VERSION_NAME=$(grep -oE '\\"versionName\\": *\\"[^\\]*' "$MANIFEST" | head -1 | sed 's/.*\\"//' || true)
  MANIFEST_SHA=$(grep -oE '[0-9a-f]{64}' "$MANIFEST" | head -1 || true)
  if [ -z "$VERSION_CODE" ] || [ -z "$MANIFEST_SHA" ]; then
    echo "update.json 解析失败" >&2
    return 1
  fi
}

gitee_current_sha() {
  local path="$1" out
  out=$(curl -fsSL --max-time 60 \
    "$GITEE_API/contents/$path?ref=$GITEE_BRANCH&access_token=$GITEE_TOKEN" 2>/dev/null || true)
  printf '%s' "$out" | grep -oE '"sha":[[:space:]]*"[0-9a-f]{40}"' | head -1 | grep -oE '[0-9a-f]{40}' || true
}

upload_to_gitee() {
  local path="$1" file="$2" message="$3"
  local expected sha method resp attempt size
  expected=$(blob_sha_of "$file")
  size=$(wc -c < "$file" | tr -d ' ')
  for attempt in 1 2 3 4; do
    sha=$(gitee_current_sha "$path")
    if [ -n "$sha" ] && [ "$sha" = "$expected" ]; then
      echo "    $path: 已是相同内容，跳过"
      return 0
    fi
    base64 < "$file" | tr -d '\n' > "$TMP/content.b64"
    if [ -n "$sha" ]; then method=PUT; else method=POST; fi
    resp="$TMP/upload-resp.json"
    if curl -fsSL --max-time 300 -X "$method" "$GITEE_API/contents/$path" \
        --data-urlencode "access_token=$GITEE_TOKEN" \
        --data-urlencode "content@$TMP/content.b64" \
        --data-urlencode "message=$message" \
        --data-urlencode "branch=$GITEE_BRANCH" \
        ${sha:+--data-urlencode "sha=$sha"} \
        -o "$resp" 2>"$TMP/curl.err"; then
      sha=$(gitee_current_sha "$path")
      if [ -n "$sha" ] && [ "$sha" = "$expected" ]; then
        echo "    $path: 已上传 ($size bytes)"
        return 0
      fi
      echo "    上传后校验不一致: got=${sha:-none} expected=$expected"
    else
      echo "    第 $attempt 次上传 $path 失败: $(tr '\n' ' ' < "$TMP/curl.err" | cut -c1-200)"
    fi
    sleep 3
  done
  echo "上传 $path 失败" >&2
  return 1
}

# 下载 -> 校验（清单与 APK 不一致时自动等待重试，兼容 GitHub CDN 延迟）
attempt=1
while true; do
  echo "==> [$attempt/$SYNC_RETRIES] 获取 GitHub 最新构建"
  fetch_manifest
  parse_manifest
  if [ -n "${APK_FILE:-}" ]; then
    fetch_apk
  else
    if [ ! -f "$APK" ] || [ "$(sha256_of "$APK")" != "$MANIFEST_SHA" ]; then
      rm -f "$APK"
      fetch_apk || true
    fi
  fi
  if [ -f "$APK" ] && [ "$(sha256_of "$APK")" = "$MANIFEST_SHA" ]; then
    break
  fi
  if [ "$attempt" -ge "$SYNC_RETRIES" ]; then
    echo "清单与 APK 的 sha256 始终不一致（清单 sha=$MANIFEST_SHA），请稍后重试" >&2
    exit 1
  fi
  echo "    清单/APK 尚未刷新到同一版本，${SYNC_RETRY_INTERVAL}s 后重试…"
  sleep "$SYNC_RETRY_INTERVAL"
  attempt=$((attempt + 1))
done
echo "==> 目标版本: $VERSION_NAME ($VERSION_CODE), sha256=$MANIFEST_SHA"

echo "==> 上传到 Gitee ($GITEE_REPO@$GITEE_BRANCH)"
upload_to_gitee "invoice-print-release.apk" "$APK" "Mirror APK v$VERSION_NAME ($VERSION_CODE)"
upload_to_gitee "update.json" "$MANIFEST" "Mirror update.json v$VERSION_NAME ($VERSION_CODE)"

echo "==> 同步完成"
echo "    清单: https://gitee.com/$GITEE_REPO/raw/$GITEE_BRANCH/update.json"
echo "    APK : https://gitee.com/$GITEE_REPO/raw/$GITEE_BRANCH/invoice-print-release.apk"
