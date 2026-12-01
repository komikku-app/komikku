#!/usr/bin/env bash
# KMK: the pinned real extensions of the desktop CI (docs/kmp-desktop/ATLAS_INSTRUCTIONS.md, ANSWER 010), listed in
# .github/desktop-test-extensions.txt (format: the comment at its top).
#
#   desktop_test_extensions.sh fetch <list> <dir>
#       Downloads each listed APK into <dir>: the URL comes from keiyoushi/extensions' index.pb at the listed commit,
#       the file must have the listed SHA-256 (else it is deleted and the script fails before anything loads it).
#   desktop_test_extensions.sh pin <list> [<commit>]
#       Prints the list's lines for the repo branch at <commit> (default: its head), with the APK names and SHA-256 of
#       that index, for a reviewed commit that bumps the list. Runs nothing it downloads.
#
# Two failures are kept apart on purpose (ANSWER 019); both fail the job and neither runs the file:
#   exit 3, "PINNED FILE GONE": the pinned commit or the APK no longer exists upstream (HTTP 404; for `pin` also: the
#       package is not in the head's index). Maintenance: Keiyoushi rewrote its branch or removed the extension;
#       re-pin in a reviewed commit (docs/kmp-desktop/CI_TEST_RELEASE.md, "A pin can vanish upstream").
#   exit 4, "HASH MISMATCH": the file downloaded from the pinned commit has another SHA-256 than the list. An alarm:
#       possible tampering, do not re-pin blindly; re-run once, then find out why.
# Any other failure (no network, HTTP 5xx, a malformed list, a list line naming an APK that its commit's index does not
# have: the line is wrong, the index of a commit never changes) exits 1 and says so.
set -euo pipefail

repo=keiyoushi/extensions
prefix=eu.kanade.tachiyomi.extension.

fail() {
  echo "::error::$*" >&2
  exit 1
}

# A pin that no longer exists upstream: maintenance, not an attack (exit code 3)
gone() {
  echo "::error::PINNED FILE GONE (maintenance, re-pin; not a hash problem): $*" >&2
  exit 3
}

# A downloaded file that is not the pinned one: possible tampering (exit code 4)
mismatch() {
  echo "::error::HASH MISMATCH (ALARM, possible tampering; do not re-pin blindly): $*" >&2
  exit 4
}

# download <url> <file>: fetches the URL (following redirects) into the file and sets http_status to the final HTTP
# status, `000` when there was no HTTP answer at all. Never fails by itself: the caller decides what a status means.
download() {
  http_status=$(curl -sSL --retry 3 -o "$2" -w '%{http_code}' "$1") || http_status=000
}

sha256() {
  if command -v sha256sum > /dev/null; then sha256sum "$1"; else shasum -a 256 "$1"; fi | cut -d ' ' -f 1
}

# The list's entries, without comments and blank lines
entries() {
  sed -e 's/#.*//' -e '/^[[:space:]]*$/d' "$1"
}

# load_index <commit>: sets index_file to the repo branch's index.pb at <commit>, decompressed, in $work (fetched once).
# Runs in the calling shell (not in $(...)), so that its exit codes reach the script.
load_index() {
  index_file="$work/index-$1.bin"
  if [ ! -f "$index_file" ]; then
    download "https://raw.githubusercontent.com/$repo/$1/index.pb" "$work/index.pb"
    case "$http_status" in
      200) ;;
      404) gone "$repo has no commit $1 (its branch was rewritten?)" ;;
      *) fail "Could not fetch index.pb of $repo commit $1 (HTTP $http_status)" ;;
    esac
    gzip -dc "$work/index.pb" > "$index_file" || fail "index.pb of $repo commit $1 is not a gzip file"
  fi
}

# url <index file> <regular expression of the APK file name>: the first download URL in the index that matches
url() {
  grep -a -o -E "https://github\.com/$repo/releases/download/[^/\"]+/$2" "$1" | head -n 1 || true
}

check_package() {
  [[ $1 =~ ^[a-z][a-z0-9_]*(\.[a-z0-9_]+)+$ ]] && [[ $1 == "$prefix"* ]] || fail "Not an extension package name: '$1'"
}

fetch() {
  local list=$1 dir=$2 package commit hash apk rest link actual count=0
  [ -f "$list" ] || fail "No list file $list"
  mkdir -p "$dir"
  while read -r package commit hash apk rest; do
    check_package "$package"
    [[ $commit =~ ^[0-9a-f]{40}$ ]] || fail "$package: '$commit' is not a full commit hash"
    [[ $hash =~ ^[0-9a-f]{64}$ ]] || fail "$package: '$hash' is not a SHA-256"
    [[ $apk =~ ^tachiyomi-[a-z0-9_.]+-v[0-9.]+\.apk$ ]] || fail "$package: '$apk' is not an APK file name"
    [ -z "$rest" ] || fail "$package: unexpected fields '$rest'"
    load_index "$commit"
    link=$(url "$index_file" "${apk//./\\.}")
    # A commit's index never changes, so a file name it lacks is a wrong list line (a typo, another package's version),
    # not a pin that vanished upstream
    [ -n "$link" ] || fail "$package: the list line is wrong: $apk is not in the index of $repo commit $commit"
    echo "$package: $link"
    download "$link" "$work/download.apk"
    case "$http_status" in
      200) ;;
      404) rm -f "$work/download.apk"; gone "$package: $link no longer exists (HTTP 404)" ;;
      *) rm -f "$work/download.apk"; fail "$package: download failed (HTTP $http_status)" ;;
    esac
    actual=$(sha256 "$work/download.apk")
    if [ "$actual" != "$hash" ]; then
      rm -f "$work/download.apk"
      mismatch "$package: $apk has SHA-256 $actual, the list pins $hash; not loaded"
    fi
    mv "$work/download.apk" "$dir/$apk"
    count=$((count + 1))
  done < <(entries "$list")
  [ "$count" -gt 0 ] || fail "No extension in $list"
  echo "$count extension(s) downloaded and verified into $dir"
}

pin() {
  local list=$1 commit=${2:-} package short link apk
  [ -f "$list" ] || fail "No list file $list"
  if [ -z "$commit" ]; then
    commit=$(git ls-remote "https://github.com/$repo.git" refs/heads/repo | cut -f 1)
  fi
  [[ $commit =~ ^[0-9a-f]{40}$ ]] || fail "'$commit' is not a full commit hash"
  load_index "$commit"
  while read -r package _; do
    check_package "$package"
    short=${package#"$prefix"}
    link=$(url "$index_file" "tachiyomi-${short//./\\.}-v[0-9.]+\.apk")
    [ -n "$link" ] || gone "$package is not in the index of $repo commit $commit (removed upstream: drop it from the list or pick a replacement)"
    apk=${link##*/}
    download "$link" "$work/download.apk"
    case "$http_status" in
      200) ;;
      404) rm -f "$work/download.apk"; gone "$package: $link no longer exists (HTTP 404)" ;;
      *) rm -f "$work/download.apk"; fail "$package: download failed (HTTP $http_status)" ;;
    esac
    echo "$package $commit $(sha256 "$work/download.apk") $apk"
    rm -f "$work/download.apk"
  done < <(entries "$list")
}

main() {
  if [ "$#" -lt 2 ]; then
    echo "usage: $0 fetch <list> <dir> | pin <list> [<commit>]" >&2
    exit 2
  fi
  work=$(mktemp -d)
  trap 'rm -rf "$work"' EXIT
  case "$1" in
    fetch)
      [ "$#" -eq 3 ] || fail "usage: $0 fetch <list> <dir>"
      fetch "$2" "$3"
      ;;
    pin)
      [ "$#" -le 3 ] || fail "usage: $0 pin <list> [<commit>]"
      pin "$2" "${3:-}"
      ;;
    *)
      echo "usage: $0 fetch <list> <dir> | pin <list> [<commit>]" >&2
      exit 2
      ;;
  esac
}

# Sourced by desktop_test_extensions_test.sh (which stubs curl): define the functions only
if [ "${BASH_SOURCE[0]}" = "$0" ]; then
  main "$@"
fi
