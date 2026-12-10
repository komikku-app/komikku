#!/usr/bin/env bash
# KMK: the pinned real extensions of the desktop CI (docs/kmp-desktop/ATLAS_INSTRUCTIONS.md, ANSWER 010), listed in
# .github/desktop-test-extensions.txt (format: the comment at its top).
#
#   desktop_test_extensions.sh fetch <list> <dir> [<cache>]
#       Downloads each listed APK into <dir>: the URL comes from keiyoushi/extensions' index.pb at the listed commit,
#       the file must have the listed SHA-256 (else it is deleted and the script fails before anything loads it).
#       KMK --> With <cache> (a folder the workflow restores from and saves to the Actions cache, INSTRUCTION 034,
#       docs/kmp-desktop/PLAN_CACHED_PINS.md): an APK found there as <sha256>.apk with that SHA-256 is used instead of
#       a download, and upstream is only probed; when upstream has lost it, a warning says "upstream file gone, tested
#       from cache; re-pin when convenient" and the line passes. A downloaded APK is also copied there, and files no
#       line names are removed from it. A cached copy with another SHA-256 is ignored and deleted. After every line
#       passed, the folder holds only files a line names, each with its SHA-256 checked (what the workflow saves).
#       <cache> must not be <dir>, hold it or lie inside it. KMK <--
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

# KMK -->
# A pin that upstream lost while the cache still has its verified file: a warning, the line passes (INSTRUCTION 034)
upstream_gone() {
  echo "::warning::$1: upstream file gone, tested from cache; re-pin when convenient ($2)"
  if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    echo "- $1: upstream file gone, tested from cache; re-pin when convenient ($2)" >> "$GITHUB_STEP_SUMMARY"
  fi
}

# probe <package> <commit> <apk>: for a file taken from the cache, whether upstream still has it (nothing is
# downloaded but the commit's index.pb, once per commit, and the first byte of the APK). Only warns or notes; it fails
# only for a list line naming an APK its commit's index lacks (wrong whatever the cache holds).
probe() {
  local package=$1 commit=$2 apk=$3 index="$work/index-$2.bin" link
  if [ ! -f "$index" ]; then
    download "https://raw.githubusercontent.com/$repo/$commit/index.pb" "$work/index.pb"
    case "$http_status" in
      200) ;;
      404)
        upstream_gone "$package" "$repo has no commit $commit"
        return 0
        ;;
      *)
        echo "::notice::$package: tested from cache; upstream not checked (index.pb: HTTP $http_status)"
        return 0
        ;;
    esac
    if ! gzip -dc "$work/index.pb" > "$index" 2> /dev/null; then
      rm -f "$index"
      echo "::notice::$package: tested from cache; upstream not checked (index.pb of $commit is not a gzip file)"
      return 0
    fi
  fi
  link=$(url "$index" "${apk//./\\.}")
  [ -n "$link" ] || fail "$package: the list line is wrong: $apk is not in the index of $repo commit $commit"
  # The first byte only (a release asset redirects to a signed address that may refuse HEAD)
  http_status=$(curl -sSL --retry 3 -r 0-0 -o /dev/null -w '%{http_code}' "$link") || http_status=000
  case "$http_status" in
    200 | 206) echo "$package: from the cache (upstream still has $link)" ;;
    404) upstream_gone "$package" "$link answers HTTP 404" ;;
    *) echo "::notice::$package: tested from cache; upstream not checked ($link: HTTP $http_status)" ;;
  esac
}

# check_cache_folder <dir> <cache>: creates the cache folder and refuses one that is the fetch folder, holds it or lies
# inside it (prune_cache would delete the fetched APKs, or the self-test would load the cached copies too)
check_cache_folder() {
  local dir cache existed=0
  [ ! -e "$2" ] || existed=1
  mkdir -p "$2"
  dir=$(cd "$1" && pwd -P)
  cache=$(cd "$2" && pwd -P)
  if [ "$cache" = "$dir" ] || [[ $dir == "$cache"/* ]] || [[ $cache == "$dir"/* ]]; then
    [ "$existed" -eq 1 ] || rmdir "$2"
    fail "the cache folder $2 must be a folder of its own, not $1, one that holds it or one inside it"
  fi
}

# prune_cache <cache> <names>: what the workflow saves (ANSWER 036, conditions 1 and 2). Every file that remains is a
# <sha256>.apk a list line names and has that SHA-256; anything else (an old pin's file, restored from an older entry by
# the key prefix, a damaged copy, a stray file or folder) is removed. Runs only when every line passed, so a failed
# fetch leaves the folder as it was and the workflow does not save it.
prune_cache() {
  local file name
  for file in "$1"/* "$1"/.[!.]*; do
    [ -e "$file" ] || continue
    name=${file##*/}
    if [[ " $2 " != *" $name "* ]]; then
      rm -rf "$file"
    elif [ ! -f "$file" ] || [ "$(sha256 "$file")" != "${name%.apk}" ]; then
      echo "::notice::the cached $name does not have that SHA-256; not kept"
      rm -rf "$file"
    fi
  done
}
# KMK <--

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

# KMK -->
# check_signer <value> <rest of the line>: the list's `signer <SHA-256>` line, the SHA-256 of the certificate every
# pinned APK must be signed with (ANSWER 036). The packaged app's `--self-test-signer` checks the APKs against it and
# fails without it; the script only checks its form, so that a malformed line fails before anything is downloaded.
check_signer() {
  [[ $1 =~ ^[0-9a-f]{64}$ ]] && [ -z "$2" ] ||
    fail "the signer line must be 'signer <lowercase SHA-256 of the signing certificate>', not 'signer $1 $2'"
}
# KMK <--

fetch() {
  local list=$1 dir=$2 package commit hash apk rest link actual count=0
  # KMK -->
  local cache=${3:-} cached kept=() from_cache=0 signers=0
  # KMK <--
  [ -f "$list" ] || fail "No list file $list"
  mkdir -p "$dir"
  # KMK -->
  [ -z "$cache" ] || check_cache_folder "$dir" "$cache"
  # KMK <--
  while read -r package commit hash apk rest; do
    # KMK -->
    if [ "$package" = signer ]; then
      check_signer "$commit" "$hash$apk$rest"
      signers=$((signers + 1))
      [ "$signers" -eq 1 ] || fail "more than one signer line in $list"
      continue
    fi
    # KMK <--
    check_package "$package"
    [[ $commit =~ ^[0-9a-f]{40}$ ]] || fail "$package: '$commit' is not a full commit hash"
    [[ $hash =~ ^[0-9a-f]{64}$ ]] || fail "$package: '$hash' is not a SHA-256"
    [[ $apk =~ ^tachiyomi-[a-z0-9_.]+-v[0-9.]+\.apk$ ]] || fail "$package: '$apk' is not an APK file name"
    [ -z "$rest" ] || fail "$package: unexpected fields '$rest'"
    # KMK -->
    if [ -n "$cache" ]; then
      kept+=("$hash.apk")
      cached="$cache/$hash.apk"
      # Something else under that name (a folder) is not a cached copy: removed, the line goes on as a miss
      [ ! -e "$cached" ] || [ -f "$cached" ] || rm -rf "$cached"
      if [ -f "$cached" ]; then
        actual=$(sha256 "$cached")
        if [ "$actual" = "$hash" ]; then
          cp "$cached" "$dir/$apk"
          probe "$package" "$commit" "$apk"
          from_cache=$((from_cache + 1))
          count=$((count + 1))
          continue
        fi
        # The cache is ours and every file in it is checked: a damaged copy is not an alarm, it is downloaded again
        echo "::notice::$package: the cached copy has SHA-256 $actual, not $hash; ignored and downloaded again"
        rm -f "$cached"
      fi
    fi
    # KMK <--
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
    # KMK -->
    [ -z "$cache" ] || cp "$dir/$apk" "$cache/$hash.apk"
    # KMK <--
    count=$((count + 1))
  done < <(entries "$list")
  [ "$count" -gt 0 ] || fail "No extension in $list"
  # KMK -->
  [ -z "$cache" ] || prune_cache "$cache" "${kept[*]}"
  if [ "$from_cache" -gt 0 ]; then
    echo "$count extension(s) verified into $dir ($from_cache from the cache)"
    return
  fi
  # KMK <--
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
    # KMK -->
    # The signer line stays as it is (a new signer is never re-pinned blindly, ANSWER 036)
    [ "$package" != signer ] || continue
    # KMK <--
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
    echo "usage: $0 fetch <list> <dir> [<cache>] | pin <list> [<commit>]" >&2
    exit 2
  fi
  work=$(mktemp -d)
  trap 'rm -rf "$work"' EXIT
  case "$1" in
    fetch)
      [ "$#" -eq 3 ] || [ "$#" -eq 4 ] || fail "usage: $0 fetch <list> <dir> [<cache>]"
      fetch "$2" "$3" "${4:-}"
      ;;
    pin)
      [ "$#" -le 3 ] || fail "usage: $0 pin <list> [<commit>]"
      pin "$2" "${3:-}"
      ;;
    *)
      echo "usage: $0 fetch <list> <dir> [<cache>] | pin <list> [<commit>]" >&2
      exit 2
      ;;
  esac
}

# Sourced by desktop_test_extensions_test.sh (which stubs curl): define the functions only
if [ "${BASH_SOURCE[0]}" = "$0" ]; then
  main "$@"
fi
