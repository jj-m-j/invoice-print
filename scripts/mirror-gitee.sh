#!/usr/bin/env bash
# invoice-print: 把 GitHub 最新构建（update.json + APK）同步到 Gitee（走 Gitee OpenAPI，不依赖 GitHub Actions）。
#
# 日常用法:
#   1) 首次配置（只做一次）:
#        mkdir -p ~/.config
#        cat > ~/.config/invoice-print-mirror.env <<'CONF'
#        GITEE_TOKEN=你的Gitee私人令牌
#        GITEE_REPO=frozen520/invoice-print
#        CONF
#        chmod 600 ~/.config/invoice-print-mirror.env
#   2) 每次 GitHub 构建完成后运行:
#        bash scripts/mirror-gitee.sh
#
# 也可以直接: GITEE_TOKEN=xxx bash mirror-gitee.sh
#
# 可选环境变量:
#   GITEE_REPO            默认 frozen520/invoice-print
#   GITEE_BRANCH          默认 dist
#   GITHUB_REPO           默认 jj-m-j/invoice-print
#   GITHUB_RELEASE_TAG    默认 latest-build
#   APK_FILE              本地 APK 路径（跳过 GitHub 下载）
#   UPDATE_JSON_FILE      本地 update.json 路径（跳过 GitHub 下载）
#   SYNC_RETRIES          清单/APK 不一致时的重试次数，默认 18
#   SYNC_RETRY_INTERVAL   重试间隔秒数，默认 10
#   MIRROR_CONFIG         配置文件路径，默认 ~/.config/invoice-print-mirror.env
set -euo pipefail

if [ "${1:-}" = "-h" ] || [ "${1:-}" = "--help" ]; then
  sed -n '2,30p' "$0" | sed 's/^# \{0,1\}//'
  exit 0
fi

CONFIG_FILE="${MIRROR_CONFIG:-$HOME/.config/invoice-print-mirror.env}"
if [ -f "$CONFIG_FILE" ]; then
  # shellcheck disable=SC1090
  . "$CONFIG_FILE"
fi
GITEE_TOKEN="${GITEE_TOKEN:-${1:-}}"
if [ -z "$GITEE_TOKEN" ]; then
  echo "缺少 GITEE_TOKEN。用法见: bash $0 --help" >&2
  exit 1
fi
for cmd in curl python3 mktemp; do
  command -v "$cmd" >/dev/null 2>&1 || { echo "缺少依赖命令: $cmd" >&2; exit 1; }
done

GITEE_REPO="${GITEE_REPO:-frozen520/invoice-print}"
GITEE_BRANCH="${GITEE_BRANCH:-dist}"
GITHUB_REPO="${GITHUB_REPO:-jj-m-j/invoice-print}"
RELEASE_TAG="${GITHUB_RELEASE_TAG:-latest-build}"
SYNC_RETRIES="${SYNC_RETRIES:-18}"
SYNC_RETRY_INTERVAL="${SYNC_RETRY_INTERVAL:-10}"

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
MANIFEST="$TMP/update.json"
APK="$TMP/app-release.apk"

fetch_manifest() {
  if [ -n "${UPDATE_JSON_FILE:-}" ]; then
    cp "$UPDATE_JSON_FILE" "$MANIFEST"
    return 0
  fi
  # GitHub API contents 不走 raw CDN 缓存；失败再退回 raw.githubusercontent.com
  if curl -fsSL --retry 2 --max-time 30 -H "User-Agent: invoice-print-mirror" \
      "https://api.github.com/repos/$GITHUB_REPO/contents/update.json?ref=main" -o "$TMP/api.json" 2>/dev/null \
     && python3 - "$TMP/api.json" "$MANIFEST" <<'PY'
import base64, json, sys
d = json.load(open(sys.argv[1]))
open(sys.argv[2], "wb").write(base64.b64decode(d["content"]))
PY
  then
    return 0
  fi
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

file_sha256() {
  python3 - "$1" <<'PY'
import hashlib, sys
h = hashlib.sha256()
with open(sys.argv[1], "rb") as f:
    for chunk in iter(lambda: f.read(1 << 20), b""):
        h.update(chunk)
print(h.hexdigest())
PY
}

parse_manifest() {
  read -r VERSION_CODE VERSION_NAME MANIFEST_SHA MANIFEST_SIZE < <(python3 - "$MANIFEST" <<'PY'
import json, sys
w = json.load(open(sys.argv[1]))
p = json.loads(w["payload"])
print(p["versionCode"], p.get("versionName", ""), p.get("sha256", ""), p.get("size", 0))
PY
  )
}

# 下载 -> 校验（清单与 APK 不一致时自动等待/重试，兼容 GitHub CDN 缓存延迟）
attempt=1
while true; do
  echo "==> [$attempt/$SYNC_RETRIES] 获取 GitHub 最新构建"
  fetch_manifest
  parse_manifest
  if [ -n "${APK_FILE:-}" ]; then
    fetch_apk
  else
    if [ ! -f "$APK" ] || [ "$(file_sha256 "$APK")" != "$MANIFEST_SHA" ]; then
      rm -f "$APK"
      fetch_apk || true
    fi
  fi
  if [ -f "$APK" ] && [ "$(file_sha256 "$APK")" = "$MANIFEST_SHA" ]; then
    break
  fi
  if [ "$attempt" -ge "$SYNC_RETRIES" ]; then
    echo "清单与 APK 的 sha256 始终不一致（清单 sha=$MANIFEST_SHA），请稍后重试或稍后使用 APK_FILE/UPDATE_JSON_FILE" >&2
    exit 1
  fi
  echo "    清单/APK 还没刷新到同一版本，${SYNC_RETRY_INTERVAL}s 后重试…"
  sleep "$SYNC_RETRY_INTERVAL"
  attempt=$((attempt + 1))
done
echo "==> 目标版本: $VERSION_NAME ($VERSION_CODE), sha256=$MANIFEST_SHA, size=$MANIFEST_SIZE"

# 上传到 Gitee：先传 APK，最后传 update.json；内容相同会自动跳过
export GITEE_TOKEN GITEE_REPO GITEE_BRANCH MANIFEST APK VERSION_CODE VERSION_NAME
echo "==> 上传到 Gitee ($GITEE_REPO@$GITEE_BRANCH)"
python3 - <<'PY'
import base64, hashlib, json, os, time, urllib.error, urllib.parse, urllib.request

token = os.environ["GITEE_TOKEN"]
repo = os.environ["GITEE_REPO"]
branch = os.environ["GITEE_BRANCH"]
version = f"v{os.environ['VERSION_NAME']} ({os.environ['VERSION_CODE']})"
api = f"https://gitee.com/api/v5/repos/{repo}"

def request(method, path, form=None, timeout=300):
    body = urllib.parse.urlencode(form).encode() if form is not None else None
    req = urllib.request.Request(
        api + path, data=body, method=method,
        headers={"Content-Type": "application/x-www-form-urlencoded"} if body else {},
    )
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        raw = resp.read()
        return json.loads(raw) if raw else {}

def blob_sha(data):
    return hashlib.sha1(b"blob %d\0" % len(data) + data).hexdigest()

def current_sha(path):
    try:
        info = request("GET", f"/contents/{path}?ref={branch}&access_token={token}", timeout=20)
        return info.get("sha") if isinstance(info, dict) else None
    except Exception:
        return None

def upload(path, file_path, message):
    data = open(file_path, "rb").read()
    expected = blob_sha(data)
    encoded = base64.b64encode(data).decode()
    last_error = None
    for attempt in range(4):
        sha = current_sha(path)
        if sha == expected:
            print(f"    {path}: 已是相同内容，跳过")
            return
        form = {"access_token": token, "content": encoded, "message": message, "branch": branch}
        method = "POST"
        if sha:
            form["sha"] = sha
            method = "PUT"
        try:
            res = request(method, f"/contents/{path}", form=form, timeout=300)
            got = (res.get("content") or {}).get("sha") if isinstance(res, dict) else None
            if got and got != expected:
                raise RuntimeError(f"sha mismatch after upload: {got} != {expected}")
            print(f"    {path}: 已上传 ({len(data)} bytes)")
            return
        except urllib.error.HTTPError as e:
            last_error = f"HTTP {e.code}: {e.read()[:200]!r}"
        except Exception as e:
            last_error = repr(e)
        print(f"    第 {attempt + 1} 次上传 {path} 失败: {last_error}")
        time.sleep(3)
    raise SystemExit(f"上传 {path} 失败: {last_error}")

upload("invoice-print-release.apk", os.environ["APK"], f"Mirror APK {version}")
upload("update.json", os.environ["MANIFEST"], f"Mirror update.json {version}")
PY

echo "==> 同步完成"
echo "    清单: https://gitee.com/$GITEE_REPO/raw/$GITEE_BRANCH/update.json"
echo "    APK : https://gitee.com/$GITEE_REPO/raw/$GITEE_BRANCH/invoice-print-release.apk"
