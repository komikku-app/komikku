#!/usr/bin/env bash
# KMK: tests of desktop_test_extensions.sh without a network (ANSWER 019): `curl` is replaced by a function that answers
# from the variables below, so the script's messages and exit codes are checked as they are:
#   exit 3 "PINNED FILE GONE" (404; `pin`: the package is not in the head's index): maintenance
#   exit 4 "HASH MISMATCH": an alarm
#   exit 1: anything else (HTTP 503, curl failing, a file name the commit's index lacks), neither of the two messages
# Run: bash .github/scripts/desktop_test_extensions_test.sh
set -uo pipefail

here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# KMK -->
# The cache cases warn into the job summary; in CI that would be the summary of the job running these tests
unset GITHUB_STEP_SUMMARY
# KMK <--
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT

package=eu.kanade.tachiyomi.extension.en.sample
commit=0123456789abcdef0123456789abcdef01234567
apk=tachiyomi-en.sample-v1.2.3.apk
content='the pinned apk'
other='another apk'
sha() { if command -v sha256sum > /dev/null; then printf '%s' "$1" | sha256sum; else printf '%s' "$1" | shasum -a 256; fi | cut -d ' ' -f 1; }
good_hash=$(sha "$content")

list="$scratch/list.txt"
printf '%s %s %s %s\n' "$package" "$commit" "$good_hash" "$apk" > "$list"

test_apk_url="https://github.com/keiyoushi/extensions/releases/download/v1.2.3/$apk"
index_with_apk() { printf 'x %s y\n' "$test_apk_url" | gzip -c; }
index_without_apk() { printf 'x https://github.com/keiyoushi/extensions/releases/download/v1/tachiyomi-en.other-v1.0.apk y\n' | gzip -c; }

# What the stub answers: INDEX_STATUS (with INDEX_KIND), APK_STATUS (with APK_BODY); CURL_EXIT is curl's own exit code
# (6: could not resolve host); a status other than 200 comes with an error page as body, never the real one
INDEX_STATUS=200
INDEX_KIND=with
CURL_EXIT=0
APK_STATUS=200
APK_BODY=$content

curl() {
  local out='' write='' url='' arg
  while [ "$#" -gt 0 ]; do
    arg=$1
    case "$arg" in
      -o) out=$2; shift ;;
      -w) write=$2; shift ;;
      --retry) shift ;;
      # KMK -->
      -r) shift ;;
      # KMK <--
      -*) ;;
      *) url=$arg ;;
    esac
    shift
  done
  local status
  [ "$CURL_EXIT" -eq 0 ] || { printf '000'; return "$CURL_EXIT"; }
  case "$url" in
    *index.pb) status=$INDEX_STATUS ;;
    *.apk) status=$APK_STATUS ;;
    *) echo "unexpected URL $url" >&2; return 22 ;;
  esac
  if [ "$status" != 200 ]; then
    printf '404: Not Found (an error page)' > "$out"
  else
    case "$url" in
      *index.pb)
        case "$INDEX_KIND" in
          with) index_with_apk > "$out" ;;
          without) index_without_apk > "$out" ;;
          garbage) printf 'not gzip' > "$out" ;;
        esac
        ;;
      *.apk) printf '%s' "$APK_BODY" > "$out" ;;
    esac
  fi
  [ "$write" = '%{http_code}' ] && printf '%s' "$status"
  return 0
}

failures=0
# check <name> <expected exit code> <expected text or ''> <forbidden text or ''> <command...>
check() {
  local name=$1 code=$2 text=$3 forbidden=$4 status output
  shift 4
  output=$("$@" 2>&1)
  status=$?
  if [ "$status" -ne "$code" ]; then
    echo "FAIL $name: exit code $status, expected $code"
    echo "$output" | sed 's/^/    /'
    failures=$((failures + 1))
  elif [ -n "$text" ] && [[ $output != *"$text"* ]]; then
    echo "FAIL $name: no '$text' in the output"
    echo "$output" | sed 's/^/    /'
    failures=$((failures + 1))
  elif [ -n "$forbidden" ] && [[ $output == *"$forbidden"* ]]; then
    echo "FAIL $name: '$forbidden' in the output"
    echo "$output" | sed 's/^/    /'
    failures=$((failures + 1))
  else
    echo "ok   $name"
  fi
}

# Each case runs in a subshell with the script's functions and a fresh work folder
run() {
  (
    # shellcheck source=desktop_test_extensions.sh
    source "$here/desktop_test_extensions.sh"
    work=$(mktemp -d)
    trap 'rm -rf "$work"' EXIT
    "$@"
  )
}

dir="$scratch/out"
rm -rf "$dir"
check "fetch: the pinned file is downloaded and verified" 0 "1 extension(s) downloaded and verified" "" run fetch "$list" "$dir"
[ -f "$dir/$apk" ] || { echo "FAIL fetch: $apk is not in $dir"; failures=$((failures + 1)); }

INDEX_STATUS=404
rm -rf "$dir"
check "fetch: the pinned commit is gone (index 404)" 3 "PINNED FILE GONE" "HASH MISMATCH" run fetch "$list" "$dir"
INDEX_STATUS=200

INDEX_KIND=without
check "fetch: the file is not in the index of the pinned commit (a wrong list line, not a vanished pin)" 1 "the list line is wrong" "PINNED FILE GONE" run fetch "$list" "$dir"
INDEX_KIND=garbage
check "fetch: an index that is not gzip" 1 "not a gzip file" "PINNED FILE GONE" run fetch "$list" "$dir"
INDEX_KIND=with

CURL_EXIT=6
check "fetch: no network (curl fails)" 1 "HTTP 000" "PINNED FILE GONE" run fetch "$list" "$dir"
check "pin: no network (curl fails)" 1 "HTTP 000" "PINNED FILE GONE" run pin "$list" "$commit"
CURL_EXIT=0

printf '# only a comment\n' > "$scratch/empty.txt"
check "fetch: a list without entries" 1 "No extension in" "" run fetch "$scratch/empty.txt" "$dir"
check "fetch: a missing list file" 1 "No list file" "" run fetch "$scratch/missing.txt" "$dir"
check "pin: a missing list file" 1 "No list file" "" run pin "$scratch/missing.txt" "$commit"

APK_STATUS=404
check "fetch: the APK itself is gone (404)" 3 "PINNED FILE GONE" "HASH MISMATCH" run fetch "$list" "$dir"
APK_STATUS=200

APK_BODY=$other
rm -rf "$dir"
check "fetch: another file than the pinned one" 4 "HASH MISMATCH" "PINNED FILE GONE" run fetch "$list" "$dir"
[ ! -e "$dir/$apk" ] || { echo "FAIL fetch: the mismatching file was kept"; failures=$((failures + 1)); }
APK_BODY=$content

APK_STATUS=503
check "fetch: a server error is neither of the two" 1 "download failed (HTTP 503)" "PINNED FILE GONE" run fetch "$list" "$dir"
APK_STATUS=200
INDEX_STATUS=503
check "fetch: an index server error is neither of the two" 1 "HTTP 503" "HASH MISMATCH" run fetch "$list" "$dir"
INDEX_STATUS=200

check "pin: prints the list's line" 0 "$package $commit $good_hash $apk" "" run pin "$list" "$commit"
INDEX_KIND=without
check "pin: an extension removed upstream is a gone pin" 3 "PINNED FILE GONE" "HASH MISMATCH" run pin "$list" "$commit"
INDEX_KIND=with
INDEX_STATUS=404
check "pin: a commit that does not exist is a gone pin" 3 "PINNED FILE GONE" "HASH MISMATCH" run pin "$list" "$commit"
INDEX_STATUS=200

# KMK -->
# The cache folder (INSTRUCTION 034): a verified cached copy is used and upstream only probed
cache="$scratch/cache"
rm -rf "$dir" "$cache"
check "fetch with a cache: a miss downloads and fills the cache" 0 "1 extension(s) downloaded and verified" "" run fetch "$list" "$dir" "$cache"
[ -f "$cache/$good_hash.apk" ] || { echo "FAIL fetch: the cache has no $good_hash.apk"; failures=$((failures + 1)); }

rm -rf "$dir"
check "fetch with a cache: a hit with upstream present says so" 0 "1 extension(s) verified into $dir (1 from the cache)" "upstream file gone" run fetch "$list" "$dir" "$cache"
[ -f "$dir/$apk" ] || { echo "FAIL fetch: the cached $apk is not in $dir"; failures=$((failures + 1)); }

APK_STATUS=404
rm -rf "$dir"
check "fetch with a cache: the APK is gone upstream, tested from cache" 0 "upstream file gone, tested from cache; re-pin when convenient" "PINNED FILE GONE" run fetch "$list" "$dir" "$cache"
[ -f "$dir/$apk" ] || { echo "FAIL fetch: the cached $apk is not in $dir"; failures=$((failures + 1)); }
summary="$scratch/summary.md"
rm -f "$summary"
GITHUB_STEP_SUMMARY=$summary
export GITHUB_STEP_SUMMARY
check "fetch with a cache: the warning goes to the job summary" 0 "" "" run fetch "$list" "$dir" "$cache"
unset GITHUB_STEP_SUMMARY
grep -q "upstream file gone" "$summary" 2> /dev/null || { echo "FAIL fetch: no warning in the job summary"; failures=$((failures + 1)); }
APK_STATUS=200

INDEX_STATUS=404
check "fetch with a cache: the commit is gone upstream, tested from cache" 0 "upstream file gone, tested from cache" "PINNED FILE GONE" run fetch "$list" "$dir" "$cache"
INDEX_STATUS=503
check "fetch with a cache: upstream unreachable is only a notice" 0 "upstream not checked" "upstream file gone" run fetch "$list" "$dir" "$cache"
INDEX_STATUS=200
CURL_EXIT=6
check "fetch with a cache: no network at all is only a notice" 0 "upstream not checked" "upstream file gone" run fetch "$list" "$dir" "$cache"
CURL_EXIT=0
INDEX_KIND=without
check "fetch with a cache: a wrong list line is still wrong" 1 "the list line is wrong" "PINNED FILE GONE" run fetch "$list" "$dir" "$cache"
INDEX_KIND=with

printf 'damaged' > "$cache/$good_hash.apk"
check "fetch with a cache: a damaged cached copy is downloaded again" 0 "ignored and downloaded again" "HASH MISMATCH" run fetch "$list" "$dir" "$cache"
[ "$(cat "$cache/$good_hash.apk")" = "$content" ] || { echo "FAIL fetch: the damaged cached copy was not replaced"; failures=$((failures + 1)); }

printf 'damaged' > "$cache/$good_hash.apk"
APK_STATUS=404
check "fetch with a cache: a damaged copy and the file gone upstream" 3 "PINNED FILE GONE" "upstream file gone" run fetch "$list" "$dir" "$cache"
APK_STATUS=200

rm -f "$cache/$good_hash.apk"
APK_BODY=$other
check "fetch with a cache: a miss with another file is still an alarm" 4 "HASH MISMATCH" "" run fetch "$list" "$dir" "$cache"
[ ! -e "$cache/$good_hash.apk" ] || { echo "FAIL fetch: the mismatching file went into the cache"; failures=$((failures + 1)); }
APK_BODY=$content

printf 'old pin' > "$cache/$(sha 'old pin').apk"
check "fetch with a cache: files of old pins are removed" 0 "1 extension(s) downloaded and verified" "" run fetch "$list" "$dir" "$cache"
[ "$(ls "$cache")" = "$good_hash.apk" ] || { echo "FAIL fetch: the cache holds $(ls "$cache" | tr '\n' ' ')"; failures=$((failures + 1)); }
# KMK <--

# KMK -->
# The `signer <SHA-256>` line (ANSWER 036): accepted once, in the right form, and never taken for a pin
signer_hash=9add655a78e96c4ec7a53ef89dccb557cb5d767489fac5e785d671a5a75d4da2
signed="$scratch/signed.txt"
{ printf '# a comment\nsigner %s  # the certificate\n' "$signer_hash"; cat "$list"; } > "$signed"
rm -rf "$dir"
check "fetch: the signer line is accepted and not counted as a pin" 0 "1 extension(s) downloaded and verified" "" run fetch "$signed" "$dir"
check "pin: the signer line is skipped" 0 "$package $commit $good_hash $apk" "signer" run pin "$signed" "$commit"
for bad in "signer" "signer $(printf %s "$signer_hash" | tr a-f A-F)" "signer ${signer_hash:1}" "signer $signer_hash extra"; do
  { printf '%s\n' "$bad"; cat "$list"; } > "$scratch/bad-signer.txt"
  check "fetch: a malformed signer line fails ('${bad:0:20}…')" 1 "the signer line must be" "PINNED FILE GONE" run fetch "$scratch/bad-signer.txt" "$dir"
done
{ printf 'signer %s\nsigner %s\n' "$signer_hash" "$signer_hash"; cat "$list"; } > "$scratch/two-signers.txt"
check "fetch: two signer lines fail" 1 "more than one signer line" "" run fetch "$scratch/two-signers.txt" "$dir"
printf 'signer %s\n' "$signer_hash" > "$scratch/only-signer.txt"
check "fetch: a list with only a signer line has no extension" 1 "No extension in" "" run fetch "$scratch/only-signer.txt" "$dir"

# The real list: exactly one signer line, equal to the Keiyoushi fingerprint the app trusts (REPO_SIGNATURE)
root=$(cd "$here/../.." && pwd)
real_signers=$(sed -e 's/#.*//' "$root/.github/desktop-test-extensions.txt" | awk '$1 == "signer" { print $2 }')
store=$(sed -n 's/^const val REPO_SIGNATURE = "\([0-9a-f]*\)".*/\1/p' "$root/domain/src/main/java/mihon/domain/extension/model/ExtensionStore.kt")
if [ -z "$store" ]; then
  echo "FAIL signer: no REPO_SIGNATURE in ExtensionStore.kt"
  failures=$((failures + 1))
elif [ "$real_signers" != "$store" ]; then
  echo "FAIL signer: the list's signer line(s) '$real_signers' differ from ExtensionStore.kt's REPO_SIGNATURE $store"
  failures=$((failures + 1))
else
  echo "ok   signer: the list's signer line equals ExtensionStore.kt's REPO_SIGNATURE"
fi
# KMK <--

if [ "$failures" -ne 0 ]; then
  echo "$failures check(s) failed"
  exit 1
fi
echo "all checks passed"
