#!/usr/bin/env bash
# Sign only an already-built release APK. Do not run Gradle with credentials.
# The protected GitHub workflow and local dry runs share these checks.
set +x
set -euo pipefail
umask 077

die() { printf '%s\n' "$*" >&2; exit 1; }

[[ $# == 4 ]] || die 'Usage: package_release.sh <build-tools-dir> <unsigned-apk> <release-notes.md> <new-output-directory>'
readonly tools="$1" unsigned="$2" notes="$3" output="$4"
readonly app_id='io.github.devayesh.popcorn'
readonly max_version_code=2100000000
readonly historical_version_floor=12
readonly version_floor="${POPCORN_ANDROID_LAST_DISTRIBUTED_VERSION_CODE:-}"
readonly fingerprint="${POPCORN_ANDROID_RELEASE_CERT_SHA256:-}"

[[ -f "$unsigned" && -s "$unsigned" && -f "$notes" && -s "$notes" ]] || die 'Unsigned APK or release notes are missing.'
[[ ! -e "$output" ]] || die 'Output directory must not already exist.'
for tool in aapt2 zipalign apksigner; do
  [[ -x "$tools/$tool" ]] || die "Missing Android build tool: $tool"
done
[[ "$version_floor" =~ ^(0|[1-9][0-9]{0,9})$ ]] &&
  (( version_floor >= historical_version_floor && version_floor <= max_version_code )) || die 'Set the highest distributed versionCode in POPCORN_ANDROID_LAST_DISTRIBUTED_VERSION_CODE.'
[[ "$fingerprint" =~ ^[[:xdigit:]]{64}$ ]] || die 'Pin the release certificate as 64 hexadecimal characters in POPCORN_ANDROID_RELEASE_CERT_SHA256.'
for name in ANDROID_KEYSTORE_BASE64 ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_ALIAS ANDROID_KEY_PASSWORD; do
  [[ -n "${!name:-}" ]] || die "Missing protected setting: $name"
done

badging() {
  "$tools/aapt2" dump badging "$1"
}
before="$(badging "$unsigned")" || die 'Unable to inspect the input APK.'
[[ "$before" != *'application-debuggable'* ]] || die 'Refusing to distribute a debuggable APK.'
package_header="$(awk '/^package: / {print; exit}' <<<"$before")"
package="$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" <<<"$package_header")"
version_code="$(sed -n "s/^.* versionCode='\([0-9]*\)'.*/\1/p" <<<"$package_header")"
version_name="$(sed -n "s/^.* versionName='\([^']*\)'.*/\1/p" <<<"$package_header")"
[[ "$package" == "$app_id" ]] || die 'APK application ID does not match the update lineage.'
[[ "$version_code" =~ ^[1-9][0-9]{0,9}$ && "$version_name" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.-]+)?$ ]] ||
  die 'Invalid release version in APK manifest.'
(( version_code > version_floor && version_code <= max_version_code )) ||
  die "APK versionCode $version_code must be greater than the recorded high-water mark ($version_floor) and within the Android distribution range."

work="$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/popcorn-release.XXXXXXXX")"
cleanup() { rm -rf -- "$work"; }
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

if "$tools/apksigner" verify "$unsigned" >"$work/input-verification.log" 2>&1; then
  die 'Input APK is already signed; use an unsigned release APK.'
fi
printf '%s' "$ANDROID_KEYSTORE_BASE64" | base64 --decode >"$work/release.keystore" ||
  die 'Unable to decode the protected Android keystore.'
unset ANDROID_KEYSTORE_BASE64

# Compare the trusted public certificate before using the private key.
keytool -exportcert -keystore "$work/release.keystore" -storepass:env ANDROID_KEYSTORE_PASSWORD \
  -alias "$ANDROID_KEY_ALIAS" -file "$work/certificate.der" >"$work/keytool.log" 2>&1 ||
  die 'Unable to read the release certificate from the protected key store.'
stored="$(sha256sum "$work/certificate.der")"
[[ "${stored%% *}" == "${fingerprint,,}" ]] || die 'Release key certificate does not match the pinned certificate.'

"$tools/zipalign" -P 16 -f 4 "$unsigned" "$work/aligned.apk"
"$tools/apksigner" sign --ks "$work/release.keystore" --ks-key-alias "$ANDROID_KEY_ALIAS" \
  --ks-pass env:ANDROID_KEYSTORE_PASSWORD --key-pass env:ANDROID_KEY_PASSWORD \
  --v4-signing-enabled false --out "$work/popcorn-android-release.apk" "$work/aligned.apk" \
  >"$work/sign.log" 2>&1 || die 'Release signing failed; check the protected key configuration.'
unset ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_PASSWORD ANDROID_KEY_ALIAS
rm -f -- "$work/release.keystore"

"$tools/apksigner" verify --verbose --print-certs "$work/popcorn-android-release.apk" >"$work/verified.txt"
mapfile -t signers < <(sed -En 's/^Signer #[0-9]+ certificate SHA-256 digest:[[:space:]]*([[:xdigit:]]{64})[[:space:]]*$/\1/p' "$work/verified.txt")
[[ "${#signers[@]}" == 1 && "${signers[0],,}" == "${fingerprint,,}" ]] ||
  die 'Verification did not find exactly the expected release signer.'
"$tools/zipalign" -c -P 16 4 "$work/popcorn-android-release.apk"
after="$(badging "$work/popcorn-android-release.apk")" || die 'Unable to inspect the signed APK.'
[[ "$(awk '/^package: / {print; exit}' <<<"$after")" == "$package_header" ]] ||
  die 'APK package metadata changed during signing.'

(
  cd "$work"
  sha256sum popcorn-android-release.apk >SHA256SUMS.txt
)
printf 'applicationId=%s\nversionCode=%s\nversionName=%s\ncertificateSha256=%s\nsourceCommit=%s\n' \
  "$package" "$version_code" "$version_name" "${signers[0],,}" "${GITHUB_SHA:-local}" >"$work/release-metadata.txt"
mkdir -- "$output"
install -m 0644 "$work/popcorn-android-release.apk" "$work/SHA256SUMS.txt" \
  "$work/release-metadata.txt" "$output/"
install -m 0644 "$notes" "$output/RELEASE-NOTES.md"
printf 'Verified %s %s (%s), signer SHA-256 %s\n' "$package" "$version_name" "$version_code" "${signers[0],,}"
